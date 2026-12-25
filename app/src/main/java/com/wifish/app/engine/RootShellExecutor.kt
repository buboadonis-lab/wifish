package com.wifish.app.engine

import java.io.BufferedReader
import java.io.DataOutputStream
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

object RootShellExecutor {

    fun executeRoot(command: String, timeoutSeconds: Long = 8L): ShellResult {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            val stdout = process.inputStream.bufferedReader().use(BufferedReader::readText)
            val stderr = process.errorStream.bufferedReader().use(BufferedReader::readText)
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                ShellResult(-1, stdout, "Command timed out after ${timeoutSeconds}s")
            } else {
                ShellResult(process.exitValue(), stdout.trim(), stderr.trim())
            }
        } catch (e: Exception) {
            ShellResult(-1, "", e.message ?: "Root execution failed")
        }
    }

    fun executeRootScript(commands: List<String>, timeoutSeconds: Long = 12L): ShellResult {
        return try {
            val process = Runtime.getRuntime().exec("su")
            DataOutputStream(process.outputStream).use { dos ->
                dos.writeBytes(commands.joinToString("\n") + "\nexit\n")
                dos.flush()
            }
            val stdout = process.inputStream.bufferedReader().use(BufferedReader::readText)
            val stderr = process.errorStream.bufferedReader().use(BufferedReader::readText)
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                ShellResult(-1, stdout, "Script timed out")
            } else {
                ShellResult(process.exitValue(), stdout.trim(), stderr.trim())
            }
        } catch (e: Exception) {
            ShellResult(-1, "", e.message ?: "Root script execution failed")
        }
    }

    fun executeLocal(command: String, timeoutSeconds: Long = 5L): ShellResult {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", command))
            val stdout = process.inputStream.bufferedReader().use(BufferedReader::readText)
            val stderr = process.errorStream.bufferedReader().use(BufferedReader::readText)
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                ShellResult(-1, stdout, "Timed out")
            } else {
                ShellResult(process.exitValue(), stdout.trim(), stderr.trim())
            }
        } catch (e: Exception) {
            ShellResult(-1, "", e.message ?: "Shell execution failed")
        }
    }

    fun isRootAvailable(): Boolean {
        val res = executeRoot("id", 4L)
        return res.isSuccess && res.stdout.contains("uid=0")
    }

    fun probeRootEnvironment(): RootEnvironmentInfo {
        val idRes = executeRoot("id", 4L)
        val rooted = idRes.isSuccess && idRes.stdout.contains("uid=0")
        if (!rooted) {
            val localIfaces = listLocalNetworkInterfaces()
            return RootEnvironmentInfo(
                isRootAvailable = false,
                suPath = "",
                hostapdPath = null,
                dnsmasqPath = null,
                iwPath = null,
                iptablesPath = null,
                wirelessInterfaces = localIfaces.filter { it.startsWith("wlan") || it.startsWith("ap") || it.startsWith("swlan") },
                upstreamInterface = localIfaces.firstOrNull { it.startsWith("rmnet") || it.startsWith("eth") || it.startsWith("wlan") } ?: "rmnet_data0"
            )
        }

        val suPath = executeRoot("which su 2>/dev/null || echo /system/bin/su", 3L).stdout.lineSequence().firstOrNull().orEmpty()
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

        return RootEnvironmentInfo(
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

    private fun findBinary(name: String): String? {
        val res = executeRoot(
            "for p in \$(which $name 2>/dev/null) /system/bin/$name /vendor/bin/$name /system/xbin/$name /data/local/tmp/$name; do [ -x \"\$p\" ] && echo \"\$p\" && break; done",
            4L
        )
        return res.stdout.lineSequence().firstOrNull { it.isNotBlank() && it.startsWith("/") }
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
