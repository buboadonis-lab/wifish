package com.wifish.app

import com.wifish.recorder.engine.CaptivePortalServer
import com.wifish.recorder.model.PortalPageConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.util.Collections

/**
 * Live-socket test of the captive-portal trap:
 * probe redirect -> fake page served -> password submitted -> captured verbatim.
 */
class CaptivePortalServerLiveTest {

    private fun http(port: Int, rawRequest: String): String =
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5000
            sock.getOutputStream().write(rawRequest.toByteArray(Charsets.UTF_8))
            sock.getOutputStream().flush()
            BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)).readText()
        }

    private fun postLogin(port: Int, encodedPassword: String): String {
        val body = "password=$encodedPassword"
        return http(
            port,
            "POST /login HTTP/1.1\r\n" +
                "Host: 127.0.0.1\r\n" +
                "Content-Type: application/x-www-form-urlencoded\r\n" +
                "Content-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\n" +
                "Connection: close\r\n\r\n$body"
        )
    }

    private fun newServer(
        cfg: PortalPageConfig,
        captured: MutableList<String>
    ): CaptivePortalServer = CaptivePortalServer(
        pageConfigProvider = { cfg },
        ssidProvider = { "WiFish-Guest" },
        answerIpProvider = { "127.0.0.1" },
        onPasswordCaptured = { password, _, _ -> captured += password }
    )

    @Test
    fun probeServesPortalPageThenCapturesEveryEntry() {
        val captured = Collections.synchronizedList(mutableListOf<String>())
        val cfg = PortalPageConfig(heading = "Cafe WiFi Sign In")
        val server = newServer(cfg, captured)
        try {
            val port = server.start(18080, enableDns = false, enablePort80Retry = false)
            assertEquals(18080, port)

            // OS connectivity probe is answered directly with the portal page
            // (200 + form, NOT the 204 it expects). This is what makes Android
            // auto-open its sign-in browser at the probe URL - no redirect,
            // and no address for the visitor to know or type.
            val probe = http(
                port,
                "GET /generate_204 HTTP/1.1\r\nHost: connectivitycheck.gstatic.com\r\nConnection: close\r\n\r\n"
            )
            assertTrue(probe, probe.contains("200"))
            assertTrue(probe, probe.contains("Cafe WiFi Sign In"))
            assertTrue(probe, probe.contains("name=\"password\""))

            // Android's other probe hostname behaves identically (host-agnostic).
            val probe2 = http(
                port,
                "GET /generate_204 HTTP/1.1\r\nHost: connectivitycheck.android.com\r\nConnection: close\r\n\r\n"
            )
            assertTrue(probe2, probe2.contains("200"))
            assertTrue(probe2, probe2.contains("name=\"password\""))

            // Any other URL serves the fake page with the password form.
            val page = http(port, "GET /anything HTTP/1.1\r\nHost: example.com\r\nConnection: close\r\n\r\n")
            assertTrue(page, page.contains("200"))
            assertTrue(page, page.contains("Cafe WiFi Sign In"))
            assertTrue(page, page.contains("name=\"password\""))

            // Submitting a password captures it verbatim and shows success (accept-all mode).
            val resp = postLogin(port, "guess123%21")
            assertTrue(resp, resp.contains("You&#39;re connected"))
            assertEquals(listOf("guess123!"), captured.toList())
        } finally {
            server.stop()
        }
    }

    @Test
    fun optionalAccessPasswordStillRecordsWrongEntries() {
        val captured = Collections.synchronizedList(mutableListOf<String>())
        val cfg = PortalPageConfig(accessPassword = "open-sesame")
        val server = newServer(cfg, captured)
        try {
            val port = server.start(18081, enableDns = false, enablePort80Retry = false)

            val wrong = postLogin(port, "not-it")
            assertTrue(wrong, wrong.contains("Incorrect password"))

            val right = postLogin(port, "open-sesame")
            assertTrue(right, right.contains("You&#39;re connected"))

            // BOTH entries recorded, in submission order.
            assertEquals(listOf("not-it", "open-sesame"), captured.toList())
        } finally {
            server.stop()
        }
    }

    @Test
    fun dnsRedirectListenerAnswersOnHighPort() {
        val server = newServer(PortalPageConfig(), mutableListOf())
        try {
            val port = server.start(
                18082,
                enableDns = true,
                enablePort80Retry = false,
                dnsPorts = listOf(18053)
            )
            assertEquals(18082, port)

            // The DNS redirector binds asynchronously; poll briefly.
            val query = buildDnsQuery("connectivitycheck.gstatic.com")
            var respBytes: ByteArray? = null
            val deadline = System.currentTimeMillis() + 5000
            while (respBytes == null && System.currentTimeMillis() < deadline) {
                try {
                    DatagramSocket().use { sock ->
                        sock.soTimeout = 700
                        sock.send(
                            DatagramPacket(query, query.size, InetAddress.getByName("127.0.0.1"), 18053)
                        )
                        val buf = ByteArray(512)
                        val packet = DatagramPacket(buf, buf.size)
                        sock.receive(packet)
                        respBytes = packet.data.copyOf(packet.length)
                    }
                } catch (_: Exception) {
                }
            }
            assertTrue("no DNS response on high port", respBytes != null)
            val r = respBytes!!
            assertEquals(1, r[7].toInt()) // ancount = 1
            assertEquals(
                listOf(127, 0, 0, 1),
                r.toList().takeLast(4).map { it.toInt() and 0xFF }
            )
        } finally {
            server.stop()
        }
    }

    private fun buildDnsQuery(host: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(
            byteArrayOf(
                0x12, 0x34, 0x01, 0x00, 0x00, 0x01,
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00
            )
        )
        for (label in host.split(".")) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        out.write(byteArrayOf(0x00, 0x01, 0x00, 0x01))
        return out.toByteArray()
    }
}
