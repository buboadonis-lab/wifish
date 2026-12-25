package com.wifish.app.engine

data class DeviceFingerprint(
    val vendor: String,
    val deviceType: String,
    val osInfo: String,
    val isRandomizedMac: Boolean,
    val signalStrengthLabel: String
)

object DeviceFingerprintAnalyzer {

    fun analyze(
        macAddress: String,
        hostname: String = "",
        userAgent: String = "",
        rssiDbm: Int? = null
    ): DeviceFingerprint {
        val normalizedMac = IpNetworkUtils.normalizeMac(macAddress)
        val vendor = if (macAddress.isNotBlank()) OuiDatabase.lookupVendor(normalizedMac) else "Unknown Vendor"
        val isRandom = if (macAddress.isNotBlank()) IpNetworkUtils.isRandomizedMac(normalizedMac) else false
        val (deviceType, osInfo) = detectDeviceAndOs(vendor, hostname, userAgent)
        val signalLabel = rssiDbm?.let { rssiToQualityLabel(it) } ?: "N/A"

        return DeviceFingerprint(
            vendor = vendor,
            deviceType = deviceType,
            osInfo = osInfo,
            isRandomizedMac = isRandom,
            signalStrengthLabel = signalLabel
        )
    }

    fun detectDeviceAndOs(vendor: String, hostname: String, userAgent: String): Pair<String, String> {
        val ua = userAgent.lowercase()
        val host = hostname.lowercase()
        val vend = vendor.lowercase()

        // 1. Inspect HTTP User-Agent first (most precise when available from Captive Portal)
        if (ua.isNotBlank()) {
            val os = when {
                ua.contains("iphone") -> {
                    val ver = extractUaVersion(ua, "os ")
                    "iOS${if (ver.isNotBlank()) " $ver" else ""}"
                }
                ua.contains("ipad") -> {
                    val ver = extractUaVersion(ua, "os ")
                    "iPadOS${if (ver.isNotBlank()) " $ver" else ""}"
                }
                ua.contains("android") -> {
                    val ver = extractUaVersion(ua, "android ")
                    val model = extractAndroidModel(userAgent)
                    buildString {
                        append("Android")
                        if (ver.isNotBlank()) append(" ").append(ver)
                        if (model.isNotBlank()) append(" (").append(model).append(")")
                    }
                }
                ua.contains("windows nt 10.0") -> "Windows 10/11"
                ua.contains("windows nt") -> "Windows"
                ua.contains("mac os x") || ua.contains("macintosh") -> {
                    val ver = extractUaVersion(ua, "mac os x ")
                    "macOS${if (ver.isNotBlank()) " $ver" else ""}"
                }
                ua.contains("cros") -> "ChromeOS"
                ua.contains("linux") -> "Linux"
                else -> "Unknown OS"
            }
            val browser = when {
                ua.contains("edg/") -> "Edge"
                ua.contains("firefox/") -> "Firefox"
                ua.contains("chrome/") && !ua.contains("safari") -> "Chrome"
                ua.contains("safari") -> "Safari"
                ua.contains("curl") -> "cURL"
                else -> ""
            }
            val type = when {
                ua.contains("ipad") || ua.contains("tablet") -> "Tablet"
                ua.contains("iphone") -> "Smartphone (iPhone)"
                ua.contains("mobile") || ua.contains("android") -> "Smartphone / Mobile"
                ua.contains("windows") || ua.contains("macintosh") || ua.contains("cros") -> "Laptop / Desktop"
                ua.contains("smart-tv") || ua.contains("appletv") -> "Smart TV"
                else -> "Network Client"
            }
            val fullOs = if (browser.isNotBlank()) "$os · $browser" else os
            return type to fullOs
        }

        // 2. Inspect DHCP / mDNS Hostname patterns
        if (host.isNotBlank()) {
            return when {
                host.contains("iphone") -> "Smartphone (iPhone)" to "Apple iOS"
                host.contains("ipad") -> "Tablet (iPad)" to "Apple iPadOS"
                host.contains("macbook") -> "Laptop (MacBook)" to "macOS"
                host.contains("imac") || host.contains("mac-") -> "Desktop (Mac)" to "macOS"
                host.contains("android") || host.contains("galaxy") || host.contains("pixel") || host.contains("redmi") || host.contains("xiaomi") || host.contains("oneplus") ->
                    "Smartphone / Tablet" to "Android"
                host.contains("desktop-") || host.contains("laptop-") || host.contains("win-") ->
                    "Laptop / Desktop" to "Windows"
                host.contains("esp32") || host.contains("esp8266") || host.contains("iot") ->
                    "IoT / Embedded Device" to "Embedded Linux / RTOS"
                host.contains("raspberrypi") ->
                    "Single-Board Computer" to "Raspberry Pi Linux"
                else -> "Wi-Fi Client" to "Hostname: $hostname"
            }
        }

        // 3. Infer from OUI Vendor
        return when {
            vend.contains("apple") -> "Apple Device (iPhone/iPad/Mac)" to "Apple Ecosystem"
            vend.contains("samsung") -> "Samsung Device (Galaxy)" to "Android / Tizen"
            vend.contains("google") -> "Google Device (Pixel/Nest)" to "Android / Google"
            vend.contains("xiaomi") || vend.contains("oneplus") || vend.contains("oppo") || vend.contains("vivo") || vend.contains("huawei") || vend.contains("motorola") || vend.contains("sony") || vend.contains("lg") || vend.contains("nokia") ->
                "Mobile Device" to "Android"
            vend.contains("intel") || vend.contains("dell") || vend.contains("hp") || vend.contains("lenovo") || vend.contains("microsoft") ->
                "Laptop / Desktop PC" to "Windows / Linux"
            vend.contains("espressif") -> "IoT Device (ESP32/ESP8266)" to "Embedded Firmware"
            vend.contains("raspberry") -> "Raspberry Pi / SBC" to "Linux"
            vend.contains("cisco") || vend.contains("tp-link") || vend.contains("netgear") || vend.contains("ubiquiti") ->
                "Network Access Point / Router" to "Network Firmware"
            vend.contains("randomized") -> "Mobile / Privacy Client" to "Randomized MAC (iOS/Android/Windows)"
            else -> "Wi-Fi Client" to "Unidentified Device"
        }
    }

    fun rssiToQualityLabel(rssiDbm: Int): String {
        return when {
            rssiDbm >= -55 -> "Excellent ($rssiDbm dBm)"
            rssiDbm >= -67 -> "Good ($rssiDbm dBm)"
            rssiDbm >= -78 -> "Fair ($rssiDbm dBm)"
            else -> "Weak ($rssiDbm dBm)"
        }
    }

    fun rssiToBars(rssiDbm: Int): Int {
        return when {
            rssiDbm >= -55 -> 4
            rssiDbm >= -67 -> 3
            rssiDbm >= -78 -> 2
            rssiDbm >= -88 -> 1
            else -> 0
        }
    }

    private fun extractUaVersion(uaLower: String, token: String): String {
        val idx = uaLower.indexOf(token)
        if (idx < 0) return ""
        val start = idx + token.length
        val sb = StringBuilder()
        var dots = 0
        for (i in start until uaLower.length) {
            val c = uaLower[i]
            if (c.isDigit()) {
                sb.append(c)
            } else if ((c == '.' || c == '_') && dots < 1) {
                sb.append('.')
                dots++
            } else {
                break
            }
        }
        return sb.toString().trimEnd('.')
    }

    private fun extractAndroidModel(userAgent: String): String {
        val match = Regex("Android[^;)]*;\\s*([^;)]+?)(?:\\s+Build|;)").find(userAgent)
        return match?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() && !it.equals("K", ignoreCase = true) } ?: ""
    }
}
