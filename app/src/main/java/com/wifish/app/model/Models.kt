package com.wifish.app.model

enum class SecurityMode(val label: String, val requiresPassword: Boolean, val hostapdKeyMgmt: String) {
    WPA2_PSK("WPA2-Personal (PSK)", true, "WPA-PSK"),
    WPA3_SAE("WPA3-Personal (SAE)", true, "SAE"),
    WPA2_WPA3_MIXED("WPA2 / WPA3 Mixed", true, "WPA-PSK SAE"),
    WPA_WPA2_PSK("WPA / WPA2 Mixed", true, "WPA-PSK"),
    OWE("Enhanced Open (OWE)", false, "OWE"),
    OPEN("Open (No 802.11 Auth)", false, "NONE");

    companion object {
        fun fromName(name: String): SecurityMode =
            entries.firstOrNull { it.name == name } ?: WPA2_PSK
    }
}

enum class WifiBand(
    val label: String,
    val hostapdHwMode: String,
    val supportedChannels: List<Int>
) {
    BAND_2GHZ("2.4 GHz", "g", listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14)),
    BAND_5GHZ("5 GHz", "a", listOf(0, 36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 132, 136, 140, 149, 153, 157, 161, 165)),
    BAND_6GHZ("6 GHz (Wi-Fi 6E)", "a", listOf(0, 1, 5, 9, 13, 17, 21, 25, 29, 33, 37, 41, 45, 49, 53, 57, 61, 65, 69, 73, 77, 81, 85, 89, 93)),
    BAND_DUAL("Dual Band (2.4 + 5 GHz)", "g", listOf(0, 1, 6, 11, 36, 44, 149)),
    BAND_AUTO("Auto Band", "g", listOf(0));

    companion object {
        fun fromName(name: String): WifiBand =
            entries.firstOrNull { it.name == name } ?: BAND_2GHZ
    }
}

enum class WifiStandard(val label: String) {
    AUTO("Auto (Best Supported)"),
    LEGACY_BG("802.11b/g (Legacy)"),
    WIFI4_N("802.11n (Wi-Fi 4)"),
    WIFI5_AC("802.11ac (Wi-Fi 5)"),
    WIFI6_AX("802.11ax (Wi-Fi 6)");

    companion object {
        fun fromName(name: String): WifiStandard =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

enum class MacFilterMode(val label: String, val description: String) {
    DISABLED("Disabled", "Allow all devices to attempt connection"),
    ALLOWLIST("Allowlist Only", "Only MACs explicitly allowed may connect"),
    BLOCKLIST("Blocklist", "Explicitly deny listed MAC addresses");

    companion object {
        fun fromName(name: String): MacFilterMode =
            entries.firstOrNull { it.name == name } ?: DISABLED
    }
}

enum class ProvisioningMode(val label: String, val description: String) {
    AUTO("Auto (Root if available, else Standard)", "Automatically selects root hostapd or Android LocalOnlyHotspot"),
    ROOT_HOSTAPD("Root hostapd + dnsmasq", "Full custom SSID, channel, hidden SSID, DHCP, NAT & live hostapd logs"),
    STANDARD_ANDROID("Standard Android Hotspot (No Root)", "Uses Android LocalOnlyHotspot + Captive Portal & ARP monitor"),
    SYSTEM_HOTSPOT_MONITOR("Monitor System Hotspot", "Monitors the device's built-in Android Personal Hotspot");

    companion object {
        fun fromName(name: String): ProvisioningMode =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

enum class HotspotRuntimeBackend(val label: String) {
    NONE("Inactive"),
    ROOT_HOSTAPD("Root hostapd + dnsmasq"),
    ANDROID_LOCAL_ONLY("Android LocalOnlyHotspot"),
    SYSTEM_HOTSPOT_MONITOR("System Hotspot Monitor")
}

enum class HotspotRunState {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR
}

enum class AttemptType(val label: String) {
    PROBE_REQUEST("Probe Request"),
    ASSOCIATION("Association"),
    AUTH_SUCCESS("Auth Success"),
    AUTH_FAILED_WRONG_PASSWORD("Wrong Password / Auth Fail"),
    PORTAL_PASSWORD_ATTEMPT("Portal Password Attempt"),
    DHCP_REQUEST("DHCP Request"),
    DISCONNECTED("Disconnected"),
    BLOCKED_BY_MAC_FILTER("Blocked by Filter"),
    PROBE_SCAN_DETECTED("Subnet Client Detected");

    companion object {
        fun fromName(name: String): AttemptType =
            entries.firstOrNull { it.name == name } ?: PROBE_SCAN_DETECTED
    }
}

enum class EventSource(val label: String) {
    HOSTAPD("hostapd"),
    LOGCAT("logcat"),
    DMESG("dmesg"),
    DHCP("DHCP"),
    ARP_SCAN("ARP / Scan"),
    CAPTIVE_PORTAL("Captive Portal"),
    SIMULATOR("Test Simulator"),
    SHIZUKU("Shizuku (shell logcat)"),
    LAN_ANNOUNCEMENT("LAN Announcement"),
    SYSTEM("System");

    companion object {
        fun fromName(name: String): EventSource =
            entries.firstOrNull { it.name == name } ?: SYSTEM
    }
}

enum class ClientAuthStatus(val label: String) {
    CONNECTED("Connected"),
    PORTAL_PENDING("Portal Pending"),
    AUTHORIZED("Authorized"),
    BLOCKED("Blocked"),
    DISCONNECTED("Disconnected");

    companion object {
        fun fromName(name: String): ClientAuthStatus =
            entries.firstOrNull { it.name == name } ?: CONNECTED
    }
}

enum class EventSeverity(val label: String) {
    INFO("Info"),
    WARNING("Warning"),
    ALERT("Alert"),
    DEBUG("Debug");

    companion object {
        fun fromName(name: String): EventSeverity =
            entries.firstOrNull { it.name == name } ?: INFO
    }
}

data class HotspotConfig(
    val profileId: Long = 1L,
    val profileName: String = "Default Secure Hotspot",
    val ssid: String = "WiFish-Hotspot",
    val password: String = "WiFish2026!",
    val securityMode: SecurityMode = SecurityMode.WPA2_PSK,
    val hiddenSsid: Boolean = false,
    val band: WifiBand = WifiBand.BAND_2GHZ,
    val channel: Int = 6,
    val countryCode: String = "US",
    val wifiStandard: WifiStandard = WifiStandard.AUTO,
    val channelWidthMhz: Int = 20,
    val beaconInterval: Int = 100,
    val maxClients: Int = 16,
    val clientIsolation: Boolean = false,
    val gatewayIp: String = "192.168.50.1",
    val subnetPrefix: Int = 24,
    val dhcpStartIp: String = "192.168.50.10",
    val dhcpEndIp: String = "192.168.50.200",
    val dhcpLeaseTime: String = "2h",
    val primaryDns: String = "1.1.1.1",
    val secondaryDns: String = "8.8.8.8",
    val shareUpstreamInternet: Boolean = true,
    val macFilterMode: MacFilterMode = MacFilterMode.DISABLED,
    val provisioningMode: ProvisioningMode = ProvisioningMode.AUTO,
    val captureWrongPasswords: Boolean = true,
    val captivePortalEnabled: Boolean = true,
    val captivePortalPasswordGate: Boolean = true,
    val captivePortalPort: Int = 8080,
    val captivePortalTitle: String = "WiFish Secure Hotspot",
    val autoBlockThreshold: Int = 3,
    val autoStopMinutes: Int = 0,
    val notifyOnNewClient: Boolean = true,
    val notifyOnWrongPassword: Boolean = true,
    val logProbeRequests: Boolean = true
) {
    val subnetMask: String
        get() = com.wifish.app.engine.IpNetworkUtils.prefixToSubnetMask(subnetPrefix)

    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        val ssidBytes = ssid.toByteArray(Charsets.UTF_8).size
        if (ssidBytes < 1 || ssidBytes > 32) {
            errors += "SSID must be between 1 and 32 UTF-8 bytes (currently $ssidBytes bytes)."
        }
        if (securityMode.requiresPassword) {
            if (password.length < 8 || password.length > 63) {
                errors += "Passphrase for ${securityMode.label} must be 8–63 characters."
            } else if (password.any { it.code !in 32..126 }) {
                errors += "Passphrase must contain printable ASCII characters only."
            }
        } else if (captivePortalEnabled && captivePortalPasswordGate && password.length < 4) {
            errors += "Captive Portal password gate requires a verification password of at least 4 characters."
        }
        if (countryCode.length != 2 || countryCode.any { !it.isLetter() }) {
            errors += "Country code must be a 2-letter ISO code (e.g. US, GB, DE)."
        }
        if (maxClients !in 1..64) {
            errors += "Max connected clients must be between 1 and 64."
        }
        if (beaconInterval !in 50..500) {
            errors += "Beacon interval must be between 50 and 500 TU."
        }
        if (channel !in band.supportedChannels) {
            errors += "Channel $channel is not valid for ${band.label}."
        }
        if (subnetPrefix !in 8..30) {
            errors += "Subnet CIDR prefix must be between /8 and /30."
        }
        val gwInt = com.wifish.app.engine.IpNetworkUtils.ipv4ToInt(gatewayIp)
        if (gwInt == null) {
            errors += "Gateway IP '$gatewayIp' is not a valid IPv4 address."
        }
        val startInt = com.wifish.app.engine.IpNetworkUtils.ipv4ToInt(dhcpStartIp)
        if (startInt == null) {
            errors += "DHCP Start IP '$dhcpStartIp' is not a valid IPv4 address."
        }
        val endInt = com.wifish.app.engine.IpNetworkUtils.ipv4ToInt(dhcpEndIp)
        if (endInt == null) {
            errors += "DHCP End IP '$dhcpEndIp' is not a valid IPv4 address."
        }
        if (gwInt != null && startInt != null && endInt != null) {
            if (startInt > endInt) {
                errors += "DHCP Start IP must be less than or equal to DHCP End IP."
            }
            if (!com.wifish.app.engine.IpNetworkUtils.sameSubnet(gatewayIp, dhcpStartIp, subnetPrefix) ||
                !com.wifish.app.engine.IpNetworkUtils.sameSubnet(gatewayIp, dhcpEndIp, subnetPrefix)
            ) {
                errors += "DHCP range ($dhcpStartIp – $dhcpEndIp) must lie inside the gateway subnet ($gatewayIp/$subnetPrefix)."
            }
            if (gwInt in startInt..endInt) {
                errors += "Gateway IP ($gatewayIp) should not fall inside the DHCP allocation range."
            }
        }
        if (com.wifish.app.engine.IpNetworkUtils.ipv4ToInt(primaryDns) == null) {
            errors += "Primary DNS '$primaryDns' is not a valid IPv4 address."
        }
        if (secondaryDns.isNotBlank() && com.wifish.app.engine.IpNetworkUtils.ipv4ToInt(secondaryDns) == null) {
            errors += "Secondary DNS '$secondaryDns' is not a valid IPv4 address."
        }
        if (captivePortalPort !in 80..65535) {
            errors += "Captive Portal HTTP port must be between 80 and 65535."
        }
        if (autoBlockThreshold !in 0..50) {
            errors += "Auto-block threshold must be between 0 (disabled) and 50."
        }
        return errors
    }

    companion object {
        /**
         * Canonical Password Recorder (honeypot) configuration: an OPEN network
         * where the Captive Portal itself acts as the lock. Clients join freely,
         * then must submit a password on the portal page - and EVERY submission
         * (correct or incorrect) is captured in plaintext with device details.
         * This is the only mode that records entered passwords on stock Android,
         * because WPA passphrases are never transmitted (handshake MIC only).
         * The quick-start action re-enforces these recorder-critical fields even
         * if the seeded profile was later edited.
         */
        fun passwordRecorderHoneypot(): HotspotConfig = HotspotConfig(
            profileName = "Password-Capture Honeypot",
            ssid = "WiFish-Guest",
            password = "WiFish2026!",
            securityMode = SecurityMode.OPEN,
            band = WifiBand.BAND_2GHZ,
            channel = 11,
            captivePortalEnabled = true,
            captivePortalPasswordGate = true,
            captivePortalPort = 80,
            captivePortalTitle = "WiFish Guest Access",
            captureWrongPasswords = true,
            notifyOnNewClient = true,
            notifyOnWrongPassword = true,
            logProbeRequests = true,
            // Never auto-block in recorder mode: every further entry must still
            // be recorded (blocking would also serve the 403 page before /auth).
            autoBlockThreshold = 0,
            maxClients = 10
        )
    }
}

data class ConnectedClient(
    val id: Long = 0,
    val macAddress: String,
    val ipAddress: String = "",
    val hostname: String = "",
    val vendor: String = "Unknown Vendor",
    val deviceType: String = "Unknown Device",
    val osInfo: String = "",
    val userAgent: String = "",
    val isRandomizedMac: Boolean = false,
    val rssiDbm: Int? = null,
    val frequencyMhz: Int? = null,
    val channel: Int? = null,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val authStatus: ClientAuthStatus = ClientAuthStatus.CONNECTED,
    val isOnline: Boolean = true,
    val portalAuthorized: Boolean = false,
    val isManuallyBlocked: Boolean = false,
    val customLabel: String = "",
    val firstSeenMs: Long = System.currentTimeMillis(),
    val lastSeenMs: Long = System.currentTimeMillis(),
    val totalConnections: Int = 1,
    val failedAuthCount: Int = 0,
    val wrongPasswordCount: Int = 0,
    val notes: String = ""
)

data class ConnectionAttempt(
    val id: Long = 0,
    val timestampMs: Long = System.currentTimeMillis(),
    val ssid: String = "",
    val macAddress: String = "",
    val ipAddress: String = "",
    val hostname: String = "",
    val vendor: String = "Unknown",
    val isRandomizedMac: Boolean = false,
    val deviceInfo: String = "",
    val attemptType: AttemptType,
    val reasonCode: Int? = null,
    val reasonDescription: String = "",
    val detailSummary: String = "",
    val rawLogLine: String = "",
    val rssiDbm: Int? = null,
    val source: EventSource = EventSource.SYSTEM
)

data class WrongPasswordRecord(
    val id: Long = 0,
    val timestampMs: Long = System.currentTimeMillis(),
    val ssid: String = "",
    val enteredPassword: String,
    val isPlaintextCaptured: Boolean,
    val macAddress: String = "",
    val ipAddress: String = "",
    val hostname: String = "",
    val vendor: String = "Unknown",
    val isRandomizedMac: Boolean = false,
    val deviceInfo: String = "",
    val userAgent: String = "",
    val source: EventSource,
    val failureReason: String = "",
    val attemptNumber: Int = 1,
    val wasAutoBlocked: Boolean = false,
    val rawEvidence: String = ""
)

data class MacFilterRule(
    val id: Long = 0,
    val macAddress: String,
    val ruleType: MacFilterMode, // ALLOWLIST or BLOCKLIST
    val label: String = "",
    val reason: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

data class HotspotEvent(
    val id: Long = 0,
    val timestampMs: Long = System.currentTimeMillis(),
    val severity: EventSeverity = EventSeverity.INFO,
    val tag: String = "WiFish",
    val message: String
)

data class HotspotProfile(
    val id: Long = 0,
    val name: String,
    val config: HotspotConfig,
    val isActive: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class LiveHotspotState(
    val runState: HotspotRunState = HotspotRunState.STOPPED,
    val backend: HotspotRuntimeBackend = HotspotRuntimeBackend.NONE,
    val activeSsid: String = "",
    val activePassword: String = "",
    val activeSecurityLabel: String = "",
    val apInterface: String = "",
    val gatewayIp: String = "",
    val captivePortalUrl: String = "",
    val startedAtMs: Long = 0L,
    val lastError: String? = null,
    val statusMessage: String = "Hotspot is stopped. Configure your Wi-Fi network and tap Start.",
    val connectedCount: Int = 0,
    val attemptsCount: Int = 0,
    val wrongPasswordCount: Int = 0,
    val blockedCount: Int = 0,
    val portalRequestsHandled: Int = 0,
    /** One-line human-readable summary of which detection sources are active, refreshed every monitor cycle. */
    val monitorStatus: String = "",
    /** Timestamp (ms) of the most recent network discovery scan cycle. */
    val lastScanMs: Long = 0L,
    /** Number of clients found by the most recent discovery scan cycle. */
    val lastScanClientCount: Int = 0
)

/**
 * Runtime snapshot of which client/attempt detection sources actually work on
 * this device/ROM. Surfaced in Diagnostics so a silent "no records" state is
 * explainable instead of mysterious.
 */
data class DetectionCapabilities(
    val softApCallbackRegistered: Boolean = false,
    val softApCallbackDetail: String = "Not registered (start the hotspot to register)",
    val systemLogcatReadable: Boolean = false,
    val arpEntriesVisible: Int = 0,
    val apInterfaceDetected: String = "",
    val apSubnetDetected: String = "",
    val rootAvailable: Boolean = false,
    /** Shizuku (shell-user) state - the no-root path to system logcat/dumpsys visibility. */
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuAuthorized: Boolean = false,
    val shizukuDetail: String = "",
    /** True while the mDNS/SSDP LAN announcement listener is bound. */
    val lanAnnouncementListening: Boolean = false,
    /** Human label of the shell backend in use: root / Shizuku / app sandbox. */
    val shellBackendLabel: String = "app sandbox",
    val notes: List<String> = emptyList()
)

data class DeviceCapabilities(
    val androidSdkInt: Int = 0,
    val deviceModel: String = "",
    val isRootAvailable: Boolean = false,
    val rootBinariesFound: List<String> = emptyList(),
    val wifi24Supported: Boolean = true,
    val wifi5Supported: Boolean = false,
    val wifi6Supported: Boolean = false,
    val wpa3SaeSupported: Boolean = false,
    val localOnlyHotspotSupported: Boolean = true,
    val detectedInterfaces: List<String> = emptyList()
)
