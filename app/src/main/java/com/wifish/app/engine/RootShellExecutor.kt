package com.wifish.app.engine

import java.io.BufferedReader
import java.io.File
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
) {
    val isSuccess: Boolean get() = exitCode == 0
}

data class RootEnvironmentInfo(
    val isRootAvailable: Boolean,
    val suPath: String,
    val hostapdPath: String?,
    val dnsmasqPath: String?,
    val iwPath: String?,
    val iptablesPath: String?,
    val wirelessInterfaces: List<String>,
    val upstreamInterface: String
)

/**
 * Executes shell commands locally or via `su`.
 *
 * Hardened against the failure mode that previously froze monitoring forever:
 * stdout/stderr are drained on separate threads while [Process.waitFor] enforces
 * a real timeout, stdin is closed immediately (so an interactive `su` prompt
 * gets EOF instead of blocking a reader thread indefinitely), and the root
 * probe result is cached instead of spawning a fresh `su` process on every
 * ARP poll cycle.
 */
object RootShellExecutor {

    private val SU_CANDIDATES = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/vendor/bin/su",
        "/sbin/su",
        "/data/local/tmp/su",
        "su"
    )

    @Volatile
    private var resolvedSuPath: String? = null

    @Volatile
    private var cachedRootAvailable: Boolean? = null

    @Volatile
    private var cachedRootAtMs: Long = 0L

    @Volatile
    private var cachedEnv: RootEnvironmentInfo? = null

    @Volatile
    private var cachedEnvAtMs: Long = 0L

    private val rootProbeLock = Any()

    fun executeRoot(command: String, timeoutSeconds: Long = 8L): ShellResult {
        return runProcess(arrayOf(resolveSuPath(), "-c", command), null, timeoutSeconds)
    }

    fun executeRootScript(commands: List<String>, timeoutSeconds: Long = 12L): ShellResult {
        val script = commands.joinToString("\n") + "\nexit\n"
        return runProcess(arrayOf(resolveSuPath()), script, timeoutSeconds)
    }

    fun executeLocal(command: String, timeoutSeconds: Long = 5L): ShellResult {
        return runProcess(arrayOf(resolveShellPath(), "-c", command), null, timeoutSeconds)
    }

    /**
     * Runs a command with the best available privilege: root `su` first, then the
     * Shizuku shell user (uid 2000, no root required), then the app sandbox.
     * This is the detection workhorse: as shell/root it can read the full system
     * logcat, `dumpsys wifi` and the complete neighbor table, which is what makes
     * failed connection attempts (wrong passwords) attributable on stock Android.
     */
    fun executeBest(command: String, timeoutSeconds: Long = 5L): ShellResult {
        if (isRootAvailable()) {
            return executeRoot(command, timeoutSeconds)
        }
        if (ShizukuBridge.isAuthorized()) {
            val process = ShizukuBridge.newProcess(arrayOf(resolveShellPath(), "-c", command))
            if (process != null) {
                return runProcessInstance(process, null, timeoutSeconds)
            }
        }
        return executeLocal(command, timeoutSeconds)
    }

    /** Runs a command as the Shizuku shell user; fails soft when Shizuku is unavailable. */
    fun executeShizuku(command: String, timeoutSeconds: Long = 5L): ShellResult {
        val process = ShizukuBridge.newProcess(arrayOf(resolveShellPath(), "-c", command))
            ?: return ShellResult(-1, "", "Shizuku unavailable or not authorized")
        return runProcessInstance(process, null, timeoutSeconds)
    }

    /** True when any privileged shell (root su or authorized Shizuku) is reachable. */
    fun hasPrivilegedShell(): Boolean = isRootAvailable() || ShizukuBridge.isAuthorized()

    /** Label of the shell backend [executeBest] would use right now. */
    fun preferredBackendLabel(): String = when {
        isRootAvailable() -> "root (su)"
        ShizukuBridge.isAuthorized() -> "Shizuku shell (uid 2000)"
        else -> "app sandbox"
    }

    private fun runProcess(argv: Array<String>, stdinText: String?, timeoutSeconds: Long): ShellResult {
        val process = try {
            Runtime.getRuntime().exec(argv)
        } catch (e: Exception) {
            return ShellResult(-1, "", e.message ?: "Process execution failed")
        }
        return runProcessInstance(process, stdinText, timeoutSeconds)
    }

    private fun runProcessInstance(process: Process, stdinText: String?, timeoutSeconds: Long): ShellResult {

        val stdoutSb = StringBuilder()
        val stderrSb = StringBuilder()
        val outThread = Thread {
            try {
                process.inputStream.bufferedReader().use { reader ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = reader.read(buf)
                        if (n <= 0) break
                        synchronized(stdoutSb) { stdoutSb.append(buf, 0, n) }
                    }
                }
            } catch (_: Exception) {
                // Stream closed on destroyForcibly — expected during timeouts.
            }
        }.apply { isDaemon = true; name = "wifish-shell-out" }
        val errThread = Thread {
            try {
                process.errorStream.bufferedReader().use { reader ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = reader.read(buf)
                        if (n <= 0) break
                        synchronized(stderrSb) { stderrSb.append(buf, 0, n) }
                    }
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; name = "wifish-shell-err" }
        outThread.start()
        errThread.start()

        // Feed stdin (if any) and close it immediately so interactive prompts
        // such as `su` permission dialogs cannot block the caller forever.
        try {
            process.outputStream.use { out ->
                if (!stdinText.isNullOrEmpty()) {
                    out.write(stdinText.toByteArray(Charsets.UTF_8))
                }
                out.flush()
            }
        } catch (_: Exception) {
        }

        val finished = try {
            process.waitFor(timeoutSeconds.coerceAtLeast(1L), TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            false
        }

        if (!finished) {
            try { process.destroyForcibly() } catch (_: Exception) {}
            outThread.join(300L)
            errThread.join(300L)
            return ShellResult(
                exitCode = -1,
                stdout = synchronized(stdoutSb) { stdoutSb.toString().trim() },
                stderr = "Command timed out after ${timeoutSeconds}s"
            )
        }

        outThread.join(500L)
        errThread.join(500L)
        val exitCode = try { process.exitValue() } catch (_: Exception) { -1 }
        return ShellResult(
            exitCode = exitCode,
            stdout = synchronized(stdoutSb) { stdoutSb.toString().trim() },
            stderr = synchronized(stderrSb) { stderrSb.toString().trim() }
        )
    }

    fun isRootAvailable(forceRefresh: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        val cached = cachedRootAvailable
        if (!forceRefresh && cached != null && now - cachedRootAtMs < 60_000L) {
            return cached
        }
        synchronized(rootProbeLock) {
            val innerNow = System.currentTimeMillis()
            val innerCached = cachedRootAvailable
            if (!forceRefresh && innerCached != null && innerNow - cachedRootAtMs < 60_000L) {
                return innerCached
            }
            val res = executeRoot("id", 4L)
            val ok = res.isSuccess && res.stdout.contains("uid=0")
            cachedRootAvailable = ok
            cachedRootAtMs = System.currentTimeMillis()
            return ok
        }
    }

    fun probeRootEnvironment(forceRefresh: Boolean = false): RootEnvironmentInfo {
        val envCached = cachedEnv
        if (!forceRefresh && envCached != null && System.currentTimeMillis() - cachedEnvAtMs < 30_000L) {
            return envCached
        }

        val rooted = isRootAvailable(forceRefresh)
        val result = if (!rooted) {
            val localIfaces = listLocalNetworkInterfaces()
            RootEnvironmentInfo(
                isRootAvailable = false,
                suPath = "",
                hostapdPath = null,
                dnsmasqPath = null,
                iwPath = null,
                iptablesPath = null,
                wirelessInterfaces = localIfaces.filter { it.startsWith("wlan") || it.startsWith("ap") || it.startsWith("swlan") },
                upstreamInterface = localIfaces.firstOrNull { it.startsWith("rmnet") || it.startsWith("eth") || it.startsWith("wlan") } ?: "rmnet_data0"
            )
        } else {
            val suPath = resolveSuPath()
            val hostapdPath = findBinary("hostapd")
            val dnsmasqPath = findBinary("dnsmasq")
            val iwPath = findBinary("iw")
            val iptablesPath = findBinary("iptables")

            val ifaces = parseNetworkInterfaceNames(
                executeRoot("ls /sys/class/net 2>/dev/null || ip -o link show", 4L).stdout
            )
            val wifiIfaces = ifaces.filter {
                it.startsWith("wlan") || it.startsWith("ap") || it.startsWith("swlan") || it.startsWith("softap")
            }.ifEmpty { listOf("wlan0") }

            val upstream = ifaces.firstOrNull {
                it.startsWith("rmnet_data") || it.startsWith("ccmni") || it.startsWith("eth") || it.startsWith("wlan0")
            } ?: "rmnet_data0"

            RootEnvironmentInfo(
                isRootAvailable = true,
                suPath = suPath,
                hostapdPath = hostapdPath,
                dnsmasqPath = dnsmasqPath,
                iwPath = iwPath,
                iptablesPath = iptablesPath,
                wirelessInterfaces = wifiIfaces,
                upstreamInterface = upstream
            )
        }

        cachedEnv = result
        cachedEnvAtMs = System.currentTimeMillis()
        return result
    }

    private fun findBinary(name: String): String? {
        val res = executeRoot(
            "for p in \$(which $name 2>/dev/null) /system/bin/$name /vendor/bin/$name /system/xbin/$name /data/local/tmp/$name; do [ -x \"\$p\" ] && echo \"\$p\" && break; done",
            4L
        )
        return res.stdout.lineSequence().firstOrNull { it.isNotBlank() && it.startsWith("/") }
    }

    fun resolveSuPath(): String {
        resolvedSuPath?.let { return it }
        for (candidate in SU_CANDIDATES) {
            if (candidate == "su") continue
            try {
                val f = File(candidate)
                if (f.exists() && f.canExecute()) {
                    resolvedSuPath = candidate
                    return candidate
                }
            } catch (_: Exception) {
                // Keep trying other candidates.
            }
        }
        resolvedSuPath = "su"
        return "su"
    }

    private fun resolveShellPath(): String {
        return try {
            if (File("/system/bin/sh").exists()) "/system/bin/sh" else "sh"
        } catch (_: Exception) {
            "sh"
        }
    }

    fun listLocalNetworkInterfaces(): List<String> {
        return try {
            java.net.NetworkInterface.getNetworkInterfaces()?.toList()?.map { it.name }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun parseNetworkInterfaceNames(output: String): List<String> {
        val trimmed = output.trim()
        if (trimmed.isEmpty()) return emptyList()
        return if (trimmed.contains(":")) {
            // `ip -o link show` format: "2: wlan0: <BROADCAST...>"
            trimmed.lineSequence().mapNotNull { line ->
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val rest = line.substring(colon + 1).trim()
                    val nextColon = rest.indexOf(':')
                    if (nextColon > 0) rest.substring(0, nextColon).substringBefore('@').trim() else null
                } else null
            }.filter { it.isNotBlank() }.distinct().toList()
        } else {
            trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }.distinct()
        }
    }
}
