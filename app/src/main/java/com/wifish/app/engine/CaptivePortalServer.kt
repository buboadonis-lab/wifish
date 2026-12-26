package com.wifish.app.engine

import android.util.Log
import com.wifish.app.model.HotspotConfig
import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class ParsedHttpRequest(
    val method: String,
    val path: String,
    val queryParams: Map<String, String>,
    val headers: Map<String, String>,
    val body: String
)

data class PortalClientInfo(
    val ipAddress: String,
    val macAddress: String,
    val hostname: String,
    val vendor: String,
    val deviceType: String,
    val osInfo: String,
    val userAgent: String,
    val isRandomizedMac: Boolean,
    val extraClientMeta: String = ""
)

class CaptivePortalServer(
    private val configProvider: () -> HotspotConfig,
    private val arpMacLookup: (String) -> String?,
    private val hostnameLookup: (String) -> String?,
    private val isClientBlocked: suspend (mac: String, ip: String) -> Boolean,
    private val onClientVisited: (PortalClientInfo) -> Unit,
    private val onWrongPasswordCaptured: (PortalClientInfo, String, Int, Boolean) -> Unit,
    /** Second parameter is the password the client entered ("" when no password gate is active). */
    private val onClientAuthorized: (PortalClientInfo, String) -> Unit,
    private val onServerEvent: (String) -> Unit,
    /**
     * Supplies the IP that DNS answers should point clients at (the portal host).
     * On the standard backend this is the system-assigned AP address, which
     * differs from the configured gateway; blank falls back to the gateway.
     */
    private val dnsAnswerIpProvider: () -> String = { "" }
) {
    companion object {
        private const val TAG = "CaptivePortalServer"

        private val CAPTIVE_PROBE_PATHS = setOf(
            "/generate_204",
            "/gen_204",
            "/hotspot-detect.html",
            "/library/test/success.html",
            "/ncsi.txt",
            "/connecttest.txt",
            "/canonical.html",
            "/success.txt",
            "/redirect"
        )

        fun parseHttpRequest(raw: String): ParsedHttpRequest? {
            if (raw.isBlank()) return null
            val headerEnd = raw.indexOf("\r\n\r\n").let { if (it >= 0) it else raw.indexOf("\n\n") }
            val headerSection = if (headerEnd >= 0) raw.substring(0, headerEnd) else raw
            val bodySection = if (headerEnd >= 0) {
                val sepLen = if (raw.substring(headerEnd).startsWith("\r\n\r\n")) 4 else 2
                raw.substring(headerEnd + sepLen)
            } else ""

            val lines = headerSection.split(Regex("\\r?\\n"))
            val requestLine = lines.firstOrNull()?.trim().orEmpty()
            val reqParts = requestLine.split(" ")
            if (reqParts.size < 2) return null

            val method = reqParts[0].uppercase(Locale.US)
            val fullTarget = reqParts[1]
            val path: String
            val queryParams: Map<String, String>
            val qIdx = fullTarget.indexOf('?')
            if (qIdx >= 0) {
                path = fullTarget.substring(0, qIdx)
                queryParams = parseFormUrlEncoded(fullTarget.substring(qIdx + 1))
            } else {
                path = fullTarget
                queryParams = emptyMap()
            }

            val headers = mutableMapOf<String, String>()
            for (i in 1 until lines.size) {
                val line = lines[i]
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase(Locale.US)
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                }
            }

            return ParsedHttpRequest(
                method = method,
                path = path,
                queryParams = queryParams,
                headers = headers,
                body = bodySection
            )
        }

        fun parseFormUrlEncoded(encoded: String): Map<String, String> {
            if (encoded.isBlank()) return emptyMap()
            val result = mutableMapOf<String, String>()
            encoded.split("&").forEach { pair ->
                if (pair.isBlank()) return@forEach
                val eq = pair.indexOf('=')
                if (eq >= 0) {
                    val key = urlDecode(pair.substring(0, eq)).trim().lowercase(Locale.US)
                    val value = urlDecode(pair.substring(eq + 1))
                    result[key] = value
                } else {
                    result[urlDecode(pair).trim().lowercase(Locale.US)] = ""
                }
            }
            return result
        }

        private fun urlDecode(value: String): String {
            return try {
                URLDecoder.decode(value, StandardCharsets.UTF_8.name())
            } catch (_: Exception) {
                value
            }
        }

        fun isCaptiveProbePath(path: String): Boolean {
            val clean = path.lowercase(Locale.US).trimEnd('/')
            return CAPTIVE_PROBE_PATHS.any { it.trimEnd('/') == clean }
        }

        fun constantTimeEquals(a: String, b: String): Boolean {
            val aBytes = a.toByteArray(StandardCharsets.UTF_8)
            val bBytes = b.toByteArray(StandardCharsets.UTF_8)
            var diff = aBytes.size xor bBytes.size
            val maxLen = maxOf(aBytes.size, bBytes.size)
            for (i in 0 until maxLen) {
                val ab = if (i < aBytes.size) aBytes[i].toInt() else 0
                val bb = if (i < bBytes.size) bBytes[i].toInt() else 0
                diff = diff or (ab xor bb)
            }
            return diff == 0
        }

        fun htmlEscape(input: String): String {
            return input
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;")
        }

        fun buildPortalLoginHtml(
            ssid: String,
            title: String,
            passwordGateEnabled: Boolean,
            errorMessage: String? = null,
            attemptCount: Int = 0
        ): String {
            val safeSsid = htmlEscape(ssid)
            val safeTitle = htmlEscape(title.ifBlank { "WiFish Hotspot Portal" })
            val safeError = errorMessage?.let { htmlEscape(it) }

            val errorBanner = if (!safeError.isNullOrBlank()) {
                """<div class="err">$safeError</div>"""
            } else ""

            val attemptSuffix = if (attemptCount > 0) " (Failed attempts: $attemptCount)" else ""
            val formBlock = if (passwordGateEnabled) {
                """
                <form method="POST" action="/auth" id="authForm">
                  <label for="password">Wi-Fi Network Password</label>
                  <input type="password" id="password" name="password" placeholder="Enter Wi-Fi password" autocomplete="off" required autofocus />
                  <input type="hidden" id="client_meta" name="client_meta" value="" />
                  <button type="submit">Verify &amp; Connect</button>
                </form>
                <div class="hint">Authorized access for <b>$safeSsid</b> requires network password verification.$attemptSuffix</div>
                """.trimIndent()
            } else {
                """
                <form method="POST" action="/auth" id="authForm">
                  <input type="hidden" id="password" name="password" value="" />
                  <input type="hidden" id="client_meta" name="client_meta" value="" />
                  <button type="submit">Accept &amp; Connect to $safeSsid</button>
                </form>
                """.trimIndent()
            }

            return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>$safeTitle</title>
              <style>
                * { box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; }
                body { margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center; background: #0B111B; color: #E6EDF5; padding: 20px; }
                .card { width: 100%; max-width: 400px; background: #131C2B; border: 1px solid #23324A; border-radius: 16px; padding: 28px 24px; box-shadow: 0 18px 40px rgba(0,0,0,0.45); }
                .badge { display: inline-block; font-size: 12px; font-weight: 600; color: #00D4FF; background: rgba(0,212,255,0.12); border: 1px solid rgba(0,212,255,0.3); border-radius: 999px; padding: 4px 12px; margin-bottom: 12px; }
                h1 { margin: 0 0 6px 0; font-size: 22px; color: #FFFFFF; }
                .sub { margin: 0 0 20px 0; font-size: 14px; color: #94A3B8; }
                label { display: block; font-size: 13px; font-weight: 600; color: #CBD5E1; margin-bottom: 8px; }
                input[type="password"] { width: 100%; padding: 13px 14px; border-radius: 10px; border: 1px solid #334155; background: #0B111B; color: #FFFFFF; font-size: 15px; outline: none; margin-bottom: 16px; }
                input[type="password"]:focus { border-color: #00D4FF; }
                button { width: 100%; padding: 13px; border: none; border-radius: 10px; background: linear-gradient(135deg, #00D4FF, #0284C7); color: #04111D; font-weight: 700; font-size: 15px; cursor: pointer; }
                .err { background: rgba(239,68,68,0.15); border: 1px solid rgba(239,68,68,0.5); color: #FCA5A5; padding: 10px 12px; border-radius: 10px; font-size: 13px; margin-bottom: 14px; }
                .hint { margin-top: 14px; font-size: 12px; color: #64748B; line-height: 1.45; text-align: center; }
              </style>
            </head>
            <body>
              <div class="card">
                <div class="badge">WI-FI ACCESS PORTAL</div>
                <h1>$safeTitle</h1>
                <p class="sub">Network: <b>$safeSsid</b></p>
                $errorBanner
                $formBlock
              </div>
              <script>
                (function(){
                  try {
                    var m = [
                      navigator.platform || '',
                      (screen.width + 'x' + screen.height),
                      navigator.language || '',
                      Intl.DateTimeFormat().resolvedOptions().timeZone || '',
                      navigator.hardwareConcurrency || ''
                    ].join(' | ');
                    var el = document.getElementById('client_meta');
                    if (el) el.value = m;
                  } catch(e) {}
                })();
              </script>
            </body>
            </html>
            """.trimIndent()
        }

        fun buildPortalSuccessHtml(ssid: String, title: String): String {
            val safeSsid = htmlEscape(ssid)
            val safeTitle = htmlEscape(title.ifBlank { "WiFish Hotspot" })
            return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>Connected — $safeTitle</title>
              <style>
                body { margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center; background: #0B111B; color: #E6EDF5; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; padding: 20px; }
                .card { width: 100%; max-width: 400px; background: #131C2B; border: 1px solid #10B981; border-radius: 16px; padding: 28px 24px; text-align: center; }
                .check { width: 56px; height: 56px; margin: 0 auto 14px; border-radius: 50%; background: rgba(16,185,129,0.18); color: #10B981; display: flex; align-items: center; justify-content: center; font-size: 28px; font-weight: 700; }
                h1 { margin: 0 0 8px 0; font-size: 22px; color: #FFFFFF; }
                p { margin: 0; font-size: 14px; color: #94A3B8; }
              </style>
            </head>
            <body>
              <div class="card">
                <div class="check">&#10003;</div>
                <h1>Access Granted</h1>
                <p>You are now authorized on <b>$safeSsid</b>. You may close this window.</p>
              </div>
            </body>
            </html>
            """.trimIndent()
        }

        fun buildBlockedHtml(ssid: String): String {
            val safeSsid = htmlEscape(ssid)
            return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>Access Denied</title>
              <style>
                body { margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center; background: #0B111B; color: #FCA5A5; font-family: sans-serif; padding: 20px; }
                .card { width: 100%; max-width: 400px; background: #1F1218; border: 1px solid #EF4444; border-radius: 16px; padding: 28px 24px; text-align: center; }
                h1 { margin: 0 0 8px 0; color: #FFFFFF; font-size: 22px; }
                p { margin: 0; font-size: 14px; color: #FCA5A5; }
              </style>
            </head>
            <body>
              <div class="card">
                <h1>Device Blocked</h1>
                <p>Your device has been blocked by the administrator of <b>$safeSsid</b> due to repeated failed authentication attempts.</p>
              </div>
            </body>
            </html>
            """.trimIndent()
        }
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var dnsSocket: DatagramSocket? = null
    private var executor: ExecutorService? = null
    private var boundHttpPort: Int = -1
    private var boundDnsPort: Int = -1
    private val wrongAttemptCounts = ConcurrentHashMap<String, Int>()
    private val extraMetadataByIp = ConcurrentHashMap<String, String>()

    val httpPort: Int get() = boundHttpPort
    val dnsPort: Int get() = boundDnsPort
    val isRunning: Boolean get() = running.get()

    fun start(bindHost: String, requestedPort: Int, dnsPortRequested: Int?): Int {
        if (running.get()) return boundHttpPort
        val bindAddr = try {
            if (bindHost.isBlank() || bindHost == "0.0.0.0") null else InetAddress.getByName(bindHost)
        } catch (_: Exception) {
            null
        }

        fun tryBind(port: Int): ServerSocket? = try {
            ServerSocket(port.coerceIn(80, 65535), 32, bindAddr)
        } catch (_: Exception) {
            null
        }
        // The requested port first (80 for the honeypot: captive-probe redirects
        // and client browsers assume the web lives on port 80), then 8080, then ephemeral.
        val socket = tryBind(requestedPort)
            ?: tryBind(8080)
            ?: ServerSocket(0, 32, null)
        serverSocket = socket
        boundHttpPort = socket.localPort
        running.set(true)
        executor = Executors.newCachedThreadPool()

        thread(name = "WiFish-Portal-Http", isDaemon = true) {
            while (running.get()) {
                try {
                    val clientSocket = socket.accept()
                    executor?.execute { handleClientSocket(clientSocket) }
                } catch (e: Exception) {
                    if (running.get()) Log.w(TAG, "Portal accept error: ${e.message}")
                }
            }
        }

        if (dnsPortRequested != null && dnsPortRequested in 1..65535) {
            startDnsRedirector(bindAddr, dnsPortRequested)
        }

        onServerEvent("Captive Portal HTTP server listening on ${bindHost.ifBlank { "0.0.0.0" }}:$boundHttpPort")
        return boundHttpPort
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        try { dnsSocket?.close() } catch (_: Exception) {}
        executor?.shutdownNow()
        serverSocket = null
        dnsSocket = null
        boundHttpPort = -1
        boundDnsPort = -1
        wrongAttemptCounts.clear()
        extraMetadataByIp.clear()
    }

    fun sendLocalTestAuthAttempt(
        password: String,
        userAgent: String = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"
    ): Result<Int> {
        val port = boundHttpPort
        if (!running.get() || port <= 0) {
            return Result.failure(IllegalStateException("Captive Portal server is not running."))
        }
        return try {
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 4000
                val body = "password=" + java.net.URLEncoder.encode(password, "UTF-8") +
                    "&client_meta=" + java.net.URLEncoder.encode("LocalTest | 1080x2400 | en-US | America/Los_Angeles", "UTF-8")
                val req = "POST /auth HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:$port\r\n" +
                    "User-Agent: $userAgent\r\n" +
                    "Content-Type: application/x-www-form-urlencoded\r\n" +
                    "Content-Length: ${body.toByteArray(StandardCharsets.UTF_8).size}\r\n" +
                    "Connection: close\r\n\r\n$body"
                sock.getOutputStream().write(req.toByteArray(StandardCharsets.UTF_8))
                sock.getOutputStream().flush()
                val respText = sock.getInputStream().bufferedReader().readText()
                val statusLine = respText.lineSequence().firstOrNull().orEmpty()
                val code = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: 0
                Result.success(code)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun resetWrongAttemptsForClient(key: String) {
        wrongAttemptCounts.remove(key)
    }

    private fun handleClientSocket(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 5000
            val remoteIp = sock.inetAddress?.hostAddress?.removePrefix("/").orEmpty()
            val input = BufferedInputStream(sock.getInputStream())
            val rawReq = readHttpRequest(input)
            val parsed = parseHttpRequest(rawReq) ?: return
            val cfg = configProvider()
            val userAgent = parsed.headers["user-agent"].orEmpty()
            val clientMeta = parsed.queryParams["meta"]
                ?: if (parsed.body.isNotBlank()) parseFormUrlEncoded(parsed.body)["client_meta"].orEmpty() else ""
            if (clientMeta.isNotBlank()) {
                extraMetadataByIp[remoteIp] = clientMeta
            }

            val clientInfo = buildClientInfo(remoteIp, userAgent.ifBlank { "HTTP Client" })

            if (runBlocking { isClientBlocked(clientInfo.macAddress, clientInfo.ipAddress) }) {
                writeHttpResponse(sock.getOutputStream(), 403, "Forbidden", buildBlockedHtml(cfg.ssid))
                return
            }

            if (parsed.method == "POST" && parsed.path.equals("/auth", ignoreCase = true)) {
                val form = parseFormUrlEncoded(parsed.body)
                val entered = form["password"] ?: form["passphrase"] ?: ""
                handleAuthSubmission(sock.getOutputStream(), cfg, clientInfo, entered)
                return
            }

            if (parsed.method == "GET" && parsed.path.equals("/client-info", ignoreCase = true)) {
                val meta = parsed.queryParams["m"].orEmpty()
                if (meta.isNotBlank()) extraMetadataByIp[remoteIp] = meta
                writeHttpResponse(sock.getOutputStream(), 200, "OK", "{\"status\":\"ok\"}", "application/json")
                return
            }

            onClientVisited(clientInfo)

            if (isCaptiveProbePath(parsed.path)) {
                // Redirect to OUR portal origin: the host the client already used
                // (which our DNS redirector answers with the AP IP) on the port we
                // actually bound. Never send clients off to the real internet host
                // on port 80, where nothing is listening.
                val hostOnly = parsed.headers["host"]?.substringBefore(":")?.takeIf { it.isNotBlank() }
                    ?: dnsAnswerIpProvider().takeIf { it.isNotBlank() }
                    ?: cfg.gatewayIp
                val location = if (boundHttpPort == 80) "http://$hostOnly/" else "http://$hostOnly:$boundHttpPort/"
                writeRedirectResponse(sock.getOutputStream(), location)
                return
            }

            if (!cfg.captivePortalPasswordGate) {
                onClientAuthorized(clientInfo, "")
                writeHttpResponse(sock.getOutputStream(), 200, "OK", buildPortalSuccessHtml(cfg.ssid, cfg.captivePortalTitle))
            } else {
                val key = clientInfo.macAddress.ifBlank { clientInfo.ipAddress }
                val attempts = wrongAttemptCounts[key] ?: 0
                val err = if (attempts > 0) "Incorrect password. Please try again." else null
                writeHttpResponse(
                    sock.getOutputStream(),
                    200,
                    "OK",
                    buildPortalLoginHtml(
                        ssid = cfg.ssid,
                        title = cfg.captivePortalTitle,
                        passwordGateEnabled = true,
                        errorMessage = err,
                        attemptCount = attempts
                    )
                )
            }
        }
    }

    private fun handleAuthSubmission(
        out: OutputStream,
        cfg: HotspotConfig,
        clientInfo: PortalClientInfo,
        enteredPassword: String
    ) {
        if (!cfg.captivePortalPasswordGate) {
            onClientAuthorized(clientInfo, enteredPassword)
            writeHttpResponse(out, 200, "OK", buildPortalSuccessHtml(cfg.ssid, cfg.captivePortalTitle))
            return
        }

        val isCorrect = constantTimeEquals(enteredPassword, cfg.password)
        if (isCorrect) {
            val key = clientInfo.macAddress.ifBlank { clientInfo.ipAddress }
            wrongAttemptCounts.remove(key)
            onClientAuthorized(clientInfo, enteredPassword)
            writeHttpResponse(out, 200, "OK", buildPortalSuccessHtml(cfg.ssid, cfg.captivePortalTitle))
        } else {
            val key = clientInfo.macAddress.ifBlank { clientInfo.ipAddress }
            val count = (wrongAttemptCounts[key] ?: 0) + 1
            wrongAttemptCounts[key] = count
            val shouldAutoBlock = cfg.autoBlockThreshold > 0 && count >= cfg.autoBlockThreshold
            onWrongPasswordCaptured(clientInfo, enteredPassword, count, shouldAutoBlock)

            if (shouldAutoBlock) {
                writeHttpResponse(out, 403, "Forbidden", buildBlockedHtml(cfg.ssid))
            } else {
                writeHttpResponse(
                    out,
                    401,
                    "Unauthorized",
                    buildPortalLoginHtml(
                        ssid = cfg.ssid,
                        title = cfg.captivePortalTitle,
                        passwordGateEnabled = true,
                        errorMessage = "Incorrect password entered (attempt #$count). Please try again.",
                        attemptCount = count
                    )
                )
            }
        }
    }

    private fun buildClientInfo(ip: String, userAgent: String): PortalClientInfo {
        val mac = arpMacLookup(ip)?.let { IpNetworkUtils.normalizeMac(it) }.orEmpty()
        val hostname = hostnameLookup(ip).orEmpty()
        val fp = DeviceFingerprintAnalyzer.analyze(mac, hostname, userAgent, null)
        return PortalClientInfo(
            ipAddress = ip,
            macAddress = mac,
            hostname = hostname,
            vendor = fp.vendor,
            deviceType = fp.deviceType,
            osInfo = fp.osInfo,
            userAgent = userAgent,
            isRandomizedMac = fp.isRandomizedMac,
            extraClientMeta = extraMetadataByIp[ip].orEmpty()
        )
    }

    private fun startDnsRedirector(bindAddr: InetAddress?, port: Int) {
        try {
            val sock = if (bindAddr != null) DatagramSocket(port, bindAddr) else DatagramSocket(port)
            dnsSocket = sock
            boundDnsPort = sock.localPort
            val answerIp = dnsAnswerIpProvider().takeIf { it.isNotBlank() }
                ?: configProvider().gatewayIp
            val gwIpBytes = try {
                InetAddress.getByName(answerIp).address
            } catch (_: Exception) {
                byteArrayOf(192.toByte(), 168.toByte(), 50, 1)
            }
            thread(name = "WiFish-Portal-DNS", isDaemon = true) {
                val buffer = ByteArray(512)
                while (running.get()) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        sock.receive(packet)
                        val response = buildCaptiveDnsResponse(packet.data, packet.length, gwIpBytes)
                        if (response != null) {
                            val reply = DatagramPacket(response, response.size, packet.address, packet.port)
                            sock.send(reply)
                        }
                    } catch (_: Exception) {
                        if (!running.get()) break
                    }
                }
            }
            onServerEvent("Captive Portal DNS redirector listening on UDP port $boundDnsPort")
        } catch (e: Exception) {
            Log.w(TAG, "Could not bind captive DNS port $port: ${e.message}")
            boundDnsPort = -1
        }
    }

    private fun buildCaptiveDnsResponse(query: ByteArray, length: Int, ipv4Answer: ByteArray): ByteArray? {
        if (length < 12 || ipv4Answer.size != 4) return null
        val qEnd = findDnsQuestionEnd(query, length) ?: return null
        val resp = ByteArray(qEnd + 16)
        resp[0] = query[0]; resp[1] = query[1]
        resp[2] = 0x81.toByte(); resp[3] = 0x80.toByte()
        resp[4] = 0; resp[5] = 1
        resp[6] = 0; resp[7] = 1
        resp[8] = 0; resp[9] = 0
        resp[10] = 0; resp[11] = 0
        System.arraycopy(query, 12, resp, 12, qEnd - 12)
        val a = qEnd
        resp[a] = 0xC0.toByte(); resp[a + 1] = 0x0C
        resp[a + 2] = 0x00; resp[a + 3] = 0x01
        resp[a + 4] = 0x00; resp[a + 5] = 0x01
        resp[a + 6] = 0x00; resp[a + 7] = 0x00; resp[a + 8] = 0x00; resp[a + 9] = 30
        resp[a + 10] = 0x00; resp[a + 11] = 0x04
        resp[a + 12] = ipv4Answer[0]
        resp[a + 13] = ipv4Answer[1]
        resp[a + 14] = ipv4Answer[2]
        resp[a + 15] = ipv4Answer[3]
        return resp
    }

    private fun findDnsQuestionEnd(buf: ByteArray, length: Int): Int? {
        var idx = 12
        while (idx < length) {
            val labelLen = buf[idx].toInt() and 0xFF
            if (labelLen == 0) {
                idx += 1
                return if (idx + 4 <= length) idx + 4 else null
            }
            if ((labelLen and 0xC0) != 0) return null
            idx += labelLen + 1
        }
        return null
    }

    private fun readHttpRequest(input: BufferedInputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(2048)
        var total = 0
        var headerEndPos = -1
        var contentLength = 0

        while (total < 32768) {
            val available = input.available()
            val toRead = if (available > 0) minOf(buf.size, available) else buf.size
            val n = input.read(buf, 0, toRead)
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n

            val currentBytes = out.toByteArray()
            val currentStr = String(currentBytes, StandardCharsets.UTF_8)
            if (headerEndPos < 0) {
                val idx = currentStr.indexOf("\r\n\r\n")
                if (idx >= 0) {
                    headerEndPos = idx + 4
                    val headersPart = currentStr.substring(0, idx).lowercase(Locale.US)
                    val clMatch = Regex("content-length:\\s*(\\d+)").find(headersPart)
                    contentLength = clMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                } else if (total >= 4096) {
                    break
                }
            }
            if (headerEndPos >= 0 && total >= headerEndPos + contentLength) {
                break
            }
        }
        return String(out.toByteArray(), StandardCharsets.UTF_8)
    }

    private fun writeHttpResponse(
        out: OutputStream,
        statusCode: Int,
        statusText: String,
        body: String,
        contentType: String = "text/html; charset=utf-8"
    ) {
        val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
        val headers = "HTTP/1.1 $statusCode $statusText\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bodyBytes.size}\r\n" +
            "Cache-Control: no-store, no-cache, must-revalidate\r\n" +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(StandardCharsets.UTF_8))
        out.write(bodyBytes)
        out.flush()
    }

    private fun writeRedirectResponse(out: OutputStream, location: String) {
        val headers = "HTTP/1.1 302 Found\r\n" +
            "Location: $location\r\n" +
            "Content-Length: 0\r\n" +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(StandardCharsets.UTF_8))
        out.flush()
    }
}
