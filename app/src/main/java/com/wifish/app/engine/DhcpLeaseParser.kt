package com.wifish.app.engine

data class DhcpLease(
    val expiryEpochSec: Long,
    val macAddress: String,
    val ipAddress: String,
    val hostname: String,
    val clientId: String = ""
)

object DhcpLeaseParser {

    /**
     * Parses standard dnsmasq.leases lines:
     * <expiry_epoch> <mac> <ip> <hostname> <client_id>
     */
    fun parseDnsmasqLeases(content: String): List<DhcpLease> {
        val leases = mutableListOf<DhcpLease>()
        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val parts = line.split(Regex("\\s+"))
            if (parts.size >= 4) {
                val expiry = parts[0].toLongOrNull() ?: 0L
                val mac = IpNetworkUtils.normalizeMac(parts[1])
                val ip = parts[2]
                val rawHost = parts[3]
                val host = if (rawHost == "*" || rawHost.isBlank()) "" else rawHost
                val clientId = if (parts.size >= 5 && parts[4] != "*") parts[4] else ""
                if (IpNetworkUtils.isValidMac(mac) && IpNetworkUtils.ipv4ToInt(ip) != null) {
                    leases += DhcpLease(
                        expiryEpochSec = expiry,
                        macAddress = mac,
                        ipAddress = ip,
                        hostname = host,
                        clientId = clientId
                    )
                }
            }
        }
        return leases
    }
}
