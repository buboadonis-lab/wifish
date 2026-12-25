package com.wifish.app.engine

object IpNetworkUtils {

    private val IPV4_REGEX = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    private val MAC_REGEX = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$")

    data class ArpEntry(
        val ipAddress: String,
        val macAddress: String,
        val deviceInterface: String,
        val flags: String = ""
    )

    fun ipv4ToInt(ip: String): Int? {
        val match = IPV4_REGEX.matchEntire(ip.trim()) ?: return null
        val octets = (1..4).map { idx ->
            val value = match.groupValues[idx].toIntOrNull() ?: return null
            if (value !in 0..255) return null
            value
        }
        return ((octets[0] and 0xFF) shl 24) or
            ((octets[1] and 0xFF) shl 16) or
            ((octets[2] and 0xFF) shl 8) or
            (octets[3] and 0xFF)
    }

    fun intToIpv4(value: Int): String {
        return "${(value ushr 24) and 0xFF}.${(value ushr 16) and 0xFF}.${(value ushr 8) and 0xFF}.${value and 0xFF}"
    }

    fun prefixToSubnetMask(prefix: Int): String {
        val safePrefix = prefix.coerceIn(0, 32)
        val mask = if (safePrefix == 0) 0 else (-1 shl (32 - safePrefix))
        return intToIpv4(mask)
    }

    fun prefixToMaskInt(prefix: Int): Int {
        val safePrefix = prefix.coerceIn(0, 32)
        return if (safePrefix == 0) 0 else (-1 shl (32 - safePrefix))
    }

    fun networkAddress(ip: String, prefix: Int): String? {
        val ipInt = ipv4ToInt(ip) ?: return null
        val mask = prefixToMaskInt(prefix)
        return intToIpv4(ipInt and mask)
    }

    fun broadcastAddress(ip: String, prefix: Int): String? {
        val ipInt = ipv4ToInt(ip) ?: return null
        val mask = prefixToMaskInt(prefix)
        return intToIpv4(ipInt or mask.inv())
    }

    fun sameSubnet(ipA: String, ipB: String, prefix: Int): Boolean {
        val a = ipv4ToInt(ipA) ?: return false
        val b = ipv4ToInt(ipB) ?: return false
        val mask = prefixToMaskInt(prefix)
        return (a and mask) == (b and mask)
    }

    fun suggestedDhcpRange(gatewayIp: String, prefix: Int): Pair<String, String> {
        val gwInt = ipv4ToInt(gatewayIp) ?: ipv4ToInt("192.168.50.1")!!
        val mask = prefixToMaskInt(prefix)
        val network = gwInt and mask
        val broadcast = gwInt or mask.inv()
        val start = if (prefix >= 30) network + 1 else network + 10
        val end = if (prefix >= 30) broadcast - 1 else broadcast - 55
        val safeStart = if (start == gwInt) start + 1 else start
        val safeEnd = maxOf(safeStart, minOf(end, broadcast - 1))
        return intToIpv4(safeStart) to intToIpv4(safeEnd)
    }

    /**
     * Enumerates usable host addresses of a subnet (excludes network and
     * broadcast addresses), capped at [maxHosts]. Used for the active ARP
     * sweep that forces AP clients to appear in the neighbor/ARP table.
     */
    fun subnetHosts(networkIp: String, prefix: Int, maxHosts: Int = 254): List<String> {
        val networkInt = ipv4ToInt(networkIp) ?: return emptyList()
        val safePrefix = prefix.coerceIn(8, 30)
        val mask = prefixToMaskInt(safePrefix)
        val start = (networkInt and mask) + 1
        val broadcast = (networkInt and mask) or mask.inv()
        val lastUsable = broadcast - 1
        val hosts = mutableListOf<String>()
        var current = start
        while (current <= lastUsable && hosts.size < maxHosts) {
            hosts += intToIpv4(current)
            current++
        }
        return hosts
    }

    fun isValidMac(mac: String): Boolean {
        return MAC_REGEX.matches(mac.trim())
    }

    fun normalizeMac(mac: String): String {
        val cleaned = mac.trim().uppercase().replace('-', ':')
        if (!MAC_REGEX.matches(cleaned)) return mac.trim().uppercase()
        return cleaned.split(':').joinToString(":") { it.padStart(2, '0') }
    }

    fun isBroadcastOrZeroMac(mac: String): Boolean {
        val norm = normalizeMac(mac)
        return norm == "00:00:00:00:00:00" || norm == "FF:FF:FF:FF:FF:FF"
    }

    /**
     * Detects whether a MAC address is locally administered (randomized privacy MAC used by iOS, Android, Windows).
     * In IEEE 802, bit 1 (0x02) of the first octet indicates a locally administered address.
     */
    fun isRandomizedMac(mac: String): Boolean {
        val norm = normalizeMac(mac)
        if (!isValidMac(norm)) return false
        val firstByte = norm.substring(0, 2).toIntOrNull(16) ?: return false
        return (firstByte and 0x02) != 0
    }

    /**
     * Parses Linux /proc/net/arp content.
     * Example:
     * IP address       HW type     Flags       HW address            Mask     Device
     * 192.168.43.22    0x1         0x2         aa:bb:cc:dd:ee:ff     *        wlan1
     */
    fun parseProcNetArp(content: String): List<ArpEntry> {
        val results = mutableListOf<ArpEntry>()
        content.lineSequence().drop(1).forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val parts = line.split(Regex("\\s+"))
            if (parts.size >= 6) {
                val ip = parts[0]
                val flags = parts[2]
                val mac = normalizeMac(parts[3])
                val dev = parts[5]
                if (ipv4ToInt(ip) != null && isValidMac(mac) && !isBroadcastOrZeroMac(mac)) {
                    results += ArpEntry(ipAddress = ip, macAddress = mac, deviceInterface = dev, flags = flags)
                }
            }
        }
        return results
    }

    /**
     * Parses `ip neigh show` output.
     * Example:
     * 192.168.50.15 dev wlan1 lladdr 3c:22:fb:11:22:33 REACHABLE
     */
    fun parseIpNeighOutput(output: String): List<ArpEntry> {
        val results = mutableListOf<ArpEntry>()
        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 4) return@forEach
            val ip = parts[0]
            if (ipv4ToInt(ip) == null) return@forEach

            var dev = ""
            var mac = ""
            var state = ""
            var i = 1
            while (i < parts.size) {
                when (parts[i]) {
                    "dev" -> if (i + 1 < parts.size) { dev = parts[i + 1]; i += 2 }
                    "lladdr" -> if (i + 1 < parts.size) { mac = normalizeMac(parts[i + 1]); i += 2 }
                    else -> {
                        state = parts[i]
                        i += 1
                    }
                }
            }
            if (isValidMac(mac) && !isBroadcastOrZeroMac(mac) && !state.equals("FAILED", ignoreCase = true)) {
                results += ArpEntry(ipAddress = ip, macAddress = mac, deviceInterface = dev, flags = state)
            }
        }
        return results
    }
}
