package com.wifish.recorder.engine

import java.util.concurrent.TimeUnit

/**
 * Optional root helper for the automatic captive-portal pop-up.
 *
 * Why this exists: stock Android reserves ports below 1024 for system
 * processes, so a normal app can never listen on UDP 53 or TCP 80 — the two
 * ports OS connectivity probes use. That is why the DNS trap cannot bind 53
 * on an unrooted phone (the error now shown in the app's diagnostics).
 *
 * Every established Android hotspot-portal app solves this the same way:
 * run the servers on unprivileged ports (DNS 8053, HTTP 8080) and, with root,
 * install `iptables` REDIRECT rules that steer guest traffic arriving on
 * ports 53/80 into them. This object does exactly that, scoped to the
 * hotspot subnet only, and removes the rules again on stop. Installing also
 * pre-deletes any stale rules from a previous crashed session.
 *
 * If root is unavailable (no `su`, or the user denies the prompt) every
 * function simply reports failure and the app falls back to the manual
 * portal address — nothing here can break the non-root flow.
 */
object RootRedirector {

    data class SuResult(val ok: Boolean, val message: String = "", val exitCode: Int = -1)

    private const val DNS_REDIRECT_PORT = 8053
    private const val HTTP_REDIRECT_PORT = 8080

    private val IPV4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    /** "192.168.43.1" -> "192.168.43.0/24". Returns null for anything malformed. */
    fun subnetCidr(ip: String): String? {
        val m = IPV4.matchEntire(ip.trim()) ?: return null
        val parts = m.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
        if (parts.any { it !in 0..255 }) return null
        return "${parts[0]}.${parts[1]}.${parts[2]}.0/24"
    }

    fun isValidCidr(cidr: String): Boolean {
        if (!cidr.endsWith("/24")) return false
        return subnetCidr(cidr.dropLast(3)) == cidr
    }

    fun installScript(cidr: String, includeDns: Boolean, includeHttp: Boolean): String {
        require(isValidCidr(cidr)) { "bad cidr: $cidr" }
        val lines = mutableListOf<String>()
        if (includeDns) {
            lines += iptablesLine(cidr, delete = true, proto = "udp", dport = 53, toPort = DNS_REDIRECT_PORT)
            lines += iptablesLine(cidr, delete = false, proto = "udp", dport = 53, toPort = DNS_REDIRECT_PORT)
        }
        if (includeHttp) {
            lines += iptablesLine(cidr, delete = true, proto = "tcp", dport = 80, toPort = HTTP_REDIRECT_PORT)
            lines += iptablesLine(cidr, delete = false, proto = "tcp", dport = 80, toPort = HTTP_REDIRECT_PORT)
        }
        return lines.joinToString("\n")
    }

    fun removeScript(cidr: String): String {
        require(isValidCidr(cidr)) { "bad cidr: $cidr" }
        return listOf(
            iptablesLine(cidr, delete = true, proto = "udp", dport = 53, toPort = DNS_REDIRECT_PORT),
            iptablesLine(cidr, delete = true, proto = "tcp", dport = 80, toPort = HTTP_REDIRECT_PORT)
        ).joinToString("\n")
    }

    private fun iptablesLine(cidr: String, delete: Boolean, proto: String, dport: Int, toPort: Int): String {
        val op = if (delete) "-D" else "-A"
        val base = "iptables -t nat $op PREROUTING -s $cidr -p $proto --dport $dport -j REDIRECT --to-port $toPort"
        // Deletes must never fail the script (rule may not exist yet / anymore).
        return if (delete) "$base 2>/dev/null || true" else base
    }

    /** True when `su` answers and reports uid 0. May prompt on-screen the first time. */
    fun checkRoot(timeoutMs: Long = 8000): Boolean {
        val r = runSu("id", timeoutMs)
        return r.ok && r.message.contains("uid=0")
    }

    fun install(cidr: String, includeDns: Boolean, includeHttp: Boolean): SuResult {
        if (!includeDns && !includeHttp) return SuResult(true, "nothing to install")
        val r = runSu(installScript(cidr, includeDns, includeHttp), 10000)
        return if (r.ok) r else SuResult(false, "iptables install failed (exit ${r.exitCode}): ${r.message.lines().firstOrNull().orEmpty()}", r.exitCode)
    }

    fun remove(cidr: String): SuResult {
        if (!isValidCidr(cidr)) return SuResult(false, "bad cidr: $cidr")
        return runSu(removeScript(cidr), 10000)
    }

    private fun runSu(script: String, timeoutMs: Long): SuResult {
        return try {
            val proc = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(true)
                .start()
            val done = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!done) {
                proc.destroyForcibly()
                return SuResult(false, "su timed out (root prompt not answered?)", -1)
            }
            val out = try {
                proc.inputStream.readBytes().toString(Charsets.UTF_8).trim()
            } catch (_: Exception) {
                ""
            }
            SuResult(proc.exitValue() == 0, out, proc.exitValue())
        } catch (e: Exception) {
            // Typically: no `su` binary at all on a stock device.
            SuResult(false, e.message ?: e.javaClass.simpleName, -1)
        }
    }
}
