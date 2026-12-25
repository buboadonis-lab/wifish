package com.wifish.app.engine

import com.wifish.app.model.AttemptType
import com.wifish.app.model.EventSource

sealed class ParsedWifiEvent {
    data class ClientConnected(
        val macAddress: String,
        val rssiDbm: Int?,
        val rawLine: String,
        val source: EventSource
    ) : ParsedWifiEvent()

    data class ClientDisconnected(
        val macAddress: String,
        val reasonCode: Int?,
        val reasonDescription: String,
        val rawLine: String,
        val source: EventSource
    ) : ParsedWifiEvent()

    data class WrongPasswordDetected(
        val macAddress: String,
        val reasonCode: Int?,
        val reasonDescription: String,
        val detailSummary: String,
        val rawLine: String,
        val source: EventSource
    ) : ParsedWifiEvent()

    data class AssociationAttempt(
        val macAddress: String,
        val attemptType: AttemptType,
        val reasonCode: Int?,
        val reasonDescription: String,
        val detailSummary: String,
        val rawLine: String,
        val source: EventSource
    ) : ParsedWifiEvent()

    data class DhcpEvent(
        val macAddress: String?,
        val ipAddress: String?,
        val hostname: String?,
        val summary: String,
        val rawLine: String
    ) : ParsedWifiEvent()

    data class ProbeRequestEvent(
        val macAddress: String,
        val probedSsid: String?,
        val rssiDbm: Int?,
        val rawLine: String
    ) : ParsedWifiEvent()
}

data class HostapdStaInfo(
    val macAddress: String,
    val rssiDbm: Int? = null,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val connectedTimeSec: Long = 0L,
    val inactiveTimeMs: Long = 0L,
    val frequencyMhz: Int? = null,
    val authorized: Boolean = false,
    val authenticated: Boolean = false
)

object HostapdLogParser {

    private val MAC_PATTERN = Regex("([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})")
    private val REASON_CODE_PATTERN = Regex("(?:reason|reason_code|reason=)[:=\\s]*([0-9]{1,3})", RegexOption.IGNORE_CASE)
    private val STATUS_CODE_PATTERN = Regex("(?:status|status_code)[:=\\s]*([0-9]{1,3})", RegexOption.IGNORE_CASE)
    private val RSSI_PATTERN = Regex("(?:rssi|signal)[:=\\s]*(-?\\d{1,3})", RegexOption.IGNORE_CASE)
    private val IP_PATTERN = Regex("\\b((?:\\d{1,3}\\.){3}\\d{1,3})\\b")
    private val HOSTNAME_PATTERN = Regex("hostname[=:\\s]+['\"]?([A-Za-z0-9._-]+)['\"]?", RegexOption.IGNORE_CASE)

    fun parseLogLine(line: String, source: EventSource = EventSource.HOSTAPD): ParsedWifiEvent? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null

        val mac = extractMac(trimmed)
        val lower = trimmed.lowercase()

        // 1. Explicit wrong password / 4-way handshake failure / PSK mismatch / MIC failure.
        // Covers hostapd (-dd) phrasings as well as Android SoftApManager / WifiService logcat
        // phrasings emitted by the system hotspot stack on stock ROMs.
        val isWrongPassword = lower.contains("4-way handshake failed") ||
            lower.contains("4way handshake failed") ||
            lower.contains("4way_handshake failed") ||
            lower.contains("possible-psk-mismatch") ||
            lower.contains("possible psk mismatch") ||
            lower.contains("psk-mismatch") ||
            lower.contains("psk mismatch") ||
            lower.contains("wrong_key") ||
            lower.contains("wrong key") ||
            lower.contains("wrong psk") ||
            lower.contains("invalid psk") ||
            lower.contains("incorrect password") ||
            lower.contains("incorrect key") ||
            lower.contains("mic failure") ||
            lower.contains("michael mic") ||
            lower.contains("handshake failed") ||
            lower.contains("handshake timeout") ||
            lower.contains("invalid mic") ||
            lower.contains("mic mismatch") ||
            (lower.contains("sae") && (lower.contains("fail") || lower.contains("timeout") || lower.contains("reject"))) ||
            (lower.contains("eapol") && lower.contains("timeout")) ||
            lower.contains("pairwise key handshake failed") ||
            lower.contains("group key handshake failed") ||
            lower.contains("authentication failed") ||
            lower.contains("authentication failure") ||
            (lower.contains("wpa:") && lower.contains("failed") && (lower.contains("eapol") || lower.contains("handshake") || lower.contains("psk") || lower.contains("pairwise") || lower.contains("group key"))) ||
            (lower.contains("eapol") && lower.contains("fail")) ||
            (lower.contains("auth") && lower.contains("fail") && (lower.contains("reason=15") || lower.contains("reason_code=15") || lower.contains("status_code=15") || lower.contains("reason=2") || lower.contains("invalid psk") || lower.contains("incorrect key")))

        if (isWrongPassword && mac != null) {
            val reasonCode = extractReasonCode(trimmed) ?: 15
            val reasonDesc = describeReasonCode(reasonCode)
            return ParsedWifiEvent.WrongPasswordDetected(
                macAddress = mac,
                reasonCode = reasonCode,
                reasonDescription = reasonDesc,
                detailSummary = "Authentication rejected / wrong password detected ($reasonDesc)",
                rawLine = trimmed,
                source = source
            )
        }

        // 2. hostapd AP-STA-POSSIBLE-PSK-MISMATCH:<mac>
        if (lower.contains("ap-sta-connected") && mac != null) {
            return ParsedWifiEvent.ClientConnected(
                macAddress = mac,
                rssiDbm = extractRssi(trimmed),
                rawLine = trimmed,
                source = source
            )
        }

        // 3. Disconnected / Deauthenticated
        val isDisconnect = lower.contains("ap-sta-disconnected") ||
            lower.contains("deauthenticating") ||
            lower.contains("deauth") ||
            lower.contains("disassociated") ||
            lower.contains("ctrl-event-disconnected") ||
            ((lower.contains("softapmanager") || lower.contains("hostapd")) && lower.contains("disconnect"))

        if (isDisconnect && mac != null) {
            val reasonCode = extractReasonCode(trimmed)
            val reasonDesc = describeReasonCode(reasonCode)
            // Reason 15 (4-way handshake timeout) or reason 14 (MIC failure) or reason 2 after auth failure often indicate wrong key
            if (reasonCode == 15 || reasonCode == 14) {
                return ParsedWifiEvent.WrongPasswordDetected(
                    macAddress = mac,
                    reasonCode = reasonCode,
                    reasonDescription = reasonDesc,
                    detailSummary = "Client deauthenticated during handshake ($reasonDesc)",
                    rawLine = trimmed,
                    source = source
                )
            }
            return ParsedWifiEvent.ClientDisconnected(
                macAddress = mac,
                reasonCode = reasonCode,
                reasonDescription = reasonDesc,
                rawLine = trimmed,
                source = source
            )
        }

        // 4. Probe Request
        if ((lower.contains("probe request") || lower.contains("probe_req") || lower.contains("sta-probe")) && mac != null) {
            val probedSsid = extractSsid(trimmed)
            return ParsedWifiEvent.ProbeRequestEvent(
                macAddress = mac,
                probedSsid = probedSsid,
                rssiDbm = extractRssi(trimmed),
                rawLine = trimmed
            )
        }

        // 5. Association / Authentication / Rejection events
        val isBlockedOrRejected = lower.contains("denied") || lower.contains("reject") || lower.contains("acl") || lower.contains("blocked")
        val isAuthOrAssoc = lower.contains("association") || lower.contains("associated") || lower.contains("authenticated") || lower.contains("auth_req") || lower.contains("ap-sta-") || lower.contains("wpa: pairwise") || lower.contains("connected station") || lower.contains("station connected") || (lower.contains("softapmanager") && lower.contains("connected"))

        if ((isBlockedOrRejected || isAuthOrAssoc) && mac != null) {
            val reasonCode = extractReasonCode(trimmed) ?: extractStatusCode(trimmed)
            val reasonDesc = describeReasonCode(reasonCode)
            val type = when {
                isBlockedOrRejected -> AttemptType.BLOCKED_BY_MAC_FILTER
                lower.contains("authenticated") || lower.contains("authorized") || lower.contains("connected") -> AttemptType.AUTH_SUCCESS
                lower.contains("assoc") -> AttemptType.ASSOCIATION
                else -> AttemptType.ASSOCIATION
            }
            return ParsedWifiEvent.AssociationAttempt(
                macAddress = mac,
                attemptType = type,
                reasonCode = reasonCode,
                reasonDescription = reasonDesc,
                detailSummary = trimmed.take(160),
                rawLine = trimmed,
                source = source
            )
        }

        // 6. DHCP events (dnsmasq / DhcpServer)
        if (lower.contains("dhcp") && (lower.contains("dhcpdiscover") || lower.contains("dhcprequest") || lower.contains("dhcpack") || lower.contains("dhcpoffer") || lower.contains("lease"))) {
            val ip = extractIp(trimmed)
            val hostname = extractHostname(trimmed)
            if (ip != null || mac != null || hostname != null) {
                return ParsedWifiEvent.DhcpEvent(
                    macAddress = mac,
                    ipAddress = ip,
                    hostname = hostname,
                    summary = trimmed.take(160),
                    rawLine = trimmed
                )
            }
        }

        return null
    }

    /**
     * Parses `hostapd_cli all_sta` output into structured STA records.
     */
    fun parseAllStaOutput(output: String): List<HostapdStaInfo> {
        val result = mutableListOf<HostapdStaInfo>()
        var currentMac: String? = null
        var rssi: Int? = null
        var rxBytes = 0L
        var txBytes = 0L
        var connTime = 0L
        var inactive = 0L
        var freq: Int? = null
        var authorized = false
        var authenticated = false

        fun flush() {
            val mac = currentMac ?: return
            result += HostapdStaInfo(
                macAddress = mac,
                rssiDbm = rssi,
                rxBytes = rxBytes,
                txBytes = txBytes,
                connectedTimeSec = connTime,
                inactiveTimeMs = inactive,
                frequencyMhz = freq,
                authorized = authorized,
                authenticated = authenticated
            )
        }

        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            if (!line.contains("=") && IpNetworkUtils.isValidMac(line)) {
                flush()
                currentMac = IpNetworkUtils.normalizeMac(line)
                rssi = null
                rxBytes = 0L
                txBytes = 0L
                connTime = 0L
                inactive = 0L
                freq = null
                authorized = false
                authenticated = false
            } else if (currentMac != null) {
                val eq = line.indexOf('=')
                if (eq > 0) {
                    val key = line.substring(0, eq).trim().lowercase()
                    val value = line.substring(eq + 1).trim()
                    when (key) {
                        "signal" -> rssi = value.toIntOrNull()
                        "rx_bytes" -> rxBytes = value.toLongOrNull() ?: 0L
                        "tx_bytes" -> txBytes = value.toLongOrNull() ?: 0L
                        "connected_time" -> connTime = value.toLongOrNull() ?: 0L
                        "inactive_msec" -> inactive = value.toLongOrNull() ?: 0L
                        "freq" -> freq = value.toIntOrNull()
                        "flags" -> {
                            val lowerFlags = value.lowercase()
                            authorized = lowerFlags.contains("[authorized]")
                            authenticated = lowerFlags.contains("[authenticated]")
                        }
                    }
                }
            }
        }
        flush()
        return result
    }

    /**
     * Extracts connected-station MAC addresses from `dumpsys wifi` output
     * (root / dumpsys-capable contexts). AOSP SoftApManager dumps connected
     * stations as WifiClient objects whose toString contains
     * `WifiClient{mMacAddress=aa:bb:cc:dd:ee:ff,mApInstanceIdentifier=wlan1}`.
     */
    fun parseDumpsysWifiStations(output: String): List<String> {
        val macs = LinkedHashSet<String>()
        val clientRegex = Regex("mMacAddress=([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})")
        clientRegex.findAll(output).forEach { match ->
            val mac = IpNetworkUtils.normalizeMac(match.groupValues[1])
            if (IpNetworkUtils.isValidMac(mac) && !IpNetworkUtils.isBroadcastOrZeroMac(mac)) {
                macs += mac
            }
        }
        // Fallback pattern for ROM variants: WifiClient{...aa:bb:cc:dd:ee:ff...}
        val genericRegex = Regex("WifiClient\\{[^}]*?([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})")
        genericRegex.findAll(output).forEach { match ->
            val mac = IpNetworkUtils.normalizeMac(match.groupValues[1])
            if (IpNetworkUtils.isValidMac(mac) && !IpNetworkUtils.isBroadcastOrZeroMac(mac)) {
                macs += mac
            }
        }
        return macs.toList()
    }

    fun extractMac(text: String): String? {
        val match = MAC_PATTERN.find(text) ?: return null
        val normalized = IpNetworkUtils.normalizeMac(match.groupValues[1])
        return if (IpNetworkUtils.isBroadcastOrZeroMac(normalized)) null else normalized
    }

    fun extractIp(text: String): String? {
        val match = IP_PATTERN.find(text) ?: return null
        val ip = match.groupValues[1]
        return if (IpNetworkUtils.ipv4ToInt(ip) != null) ip else null
    }

    fun extractHostname(text: String): String? {
        val match = HOSTNAME_PATTERN.find(text) ?: return null
        return match.groupValues[1].takeIf { it.isNotBlank() }
    }

    private fun extractReasonCode(text: String): Int? {
        val match = REASON_CODE_PATTERN.find(text) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun extractStatusCode(text: String): Int? {
        val match = STATUS_CODE_PATTERN.find(text) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun extractRssi(text: String): Int? {
        val match = RSSI_PATTERN.find(text) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun extractSsid(text: String): String? {
        val regex = Regex("SSID[:=\\s]+['\"]([^'\"]{1,32})['\"]", RegexOption.IGNORE_CASE)
        return regex.find(text)?.groupValues?.get(1)
    }

    /**
     * Cheap keyword pre-filter for raw logcat dumps: lines that cannot possibly
     * describe a Soft AP / hostapd / DHCP client event are dropped before the
     * full parser runs. Deliberately broad - the parser makes the final call.
     */
    fun isPotentiallyRelevantLogLine(line: String): Boolean {
        if (line.isBlank()) return false
        val lower = line.lowercase()
        return RELEVANCE_KEYWORDS.any { lower.contains(it) }
    }

    private val RELEVANCE_KEYWORDS = listOf(
        "softap", "hotspot", "hostapd", "wpa:", "wpa_", "eapol", "sae", "dhcp",
        "probe", "assoc", "auth", "station", "sta ", "psk", "mic failure",
        "handshake", "ap-sta", "ctrl-event"
    )

    fun describeReasonCode(code: Int?): String {
        return when (code) {
            null -> "802.11 Authentication Event"
            1 -> "Reason 1: Unspecified failure"
            2 -> "Reason 2: Previous authentication no longer valid"
            3 -> "Reason 3: Deauthenticated because STA is leaving"
            4 -> "Reason 4: Disassociated due to inactivity"
            5 -> "Reason 5: Disassociated (AP unable to handle all STAs)"
            6 -> "Reason 6: Class 2 frame received from nonauthenticated STA"
            7 -> "Reason 7: Class 3 frame received from nonassociated STA"
            8 -> "Reason 8: Disassociated because STA is leaving BSS"
            14 -> "Reason 14: Message Integrity Code (MIC) failure — Wrong Password"
            15 -> "Reason 15: 4-Way Handshake timeout — Incorrect Password (PSK Mismatch)"
            16 -> "Reason 16: Group key handshake timeout"
            17 -> "Reason 17: IE in 4-Way Handshake differs from (Re)AssocReq"
            18 -> "Reason 18: Invalid group cipher"
            19 -> "Reason 19: Invalid pairwise cipher"
            20 -> "Reason 20: Invalid AKMP"
            23 -> "Reason 23: IEEE 802.1X authentication failed"
            202 -> "Reason 202: Authentication failed (WPS / Invalid Passphrase)"
            else -> "Reason $code: IEEE 802.11 disconnect/auth event"
        }
    }
}
