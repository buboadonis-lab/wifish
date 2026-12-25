package com.wifish.app.engine

/**
 * Built-in IEEE OUI (Organizationally Unique Identifier) vendor lookup table.
 * Used locally with zero external network dependencies to identify client hardware vendors.
 */
object OuiDatabase {

    private val OUI_MAP: Map<String, String> = mapOf(
        // Apple
        "00:03:93" to "Apple", "00:05:02" to "Apple", "00:0A:27" to "Apple", "00:0A:95" to "Apple",
        "00:0D:93" to "Apple", "00:10:FA" to "Apple", "00:11:24" to "Apple", "00:14:51" to "Apple",
        "00:16:CB" to "Apple", "00:17:F2" to "Apple", "00:19:E3" to "Apple", "00:1B:63" to "Apple",
        "00:1C:B3" to "Apple", "00:1D:4F" to "Apple", "00:1E:52" to "Apple", "00:1E:C2" to "Apple",
        "00:1F:5B" to "Apple", "00:1F:F3" to "Apple", "00:21:E9" to "Apple", "00:22:41" to "Apple",
        "00:23:12" to "Apple", "00:23:32" to "Apple", "00:23:6C" to "Apple", "00:23:DF" to "Apple",
        "00:24:36" to "Apple", "00:25:00" to "Apple", "00:25:4B" to "Apple", "00:25:BC" to "Apple",
        "00:26:08" to "Apple", "00:26:4A" to "Apple", "00:26:B0" to "Apple", "00:26:BB" to "Apple",
        "28:CF:E9" to "Apple", "3C:22:FB" to "Apple", "3C:15:C2" to "Apple", "40:A6:D9" to "Apple",
        "44:00:10" to "Apple", "48:D7:05" to "Apple", "54:26:96" to "Apple", "58:55:CA" to "Apple",
        "60:03:08" to "Apple", "60:F8:1D" to "Apple", "64:A3:CB" to "Apple", "70:56:81" to "Apple",
        "78:7B:8A" to "Apple", "7C:D1:C3" to "Apple", "80:BE:05" to "Apple", "88:66:A5" to "Apple",
        "8C:85:90" to "Apple", "90:72:40" to "Apple", "98:01:A7" to "Apple", "A4:83:E7" to "Apple",
        "AC:BC:32" to "Apple", "B0:34:95" to "Apple", "B8:E8:56" to "Apple", "C8:69:CD" to "Apple",
        "CC:08:8D" to "Apple", "D0:03:4B" to "Apple", "D4:61:9D" to "Apple", "DC:2B:2A" to "Apple",
        "E0:AC:CB" to "Apple", "E4:CE:8F" to "Apple", "F0:18:98" to "Apple", "F4:5C:89" to "Apple",
        // Samsung
        "00:07:AB" to "Samsung", "00:12:47" to "Samsung", "00:15:99" to "Samsung", "00:16:32" to "Samsung",
        "00:17:D5" to "Samsung", "00:18:AF" to "Samsung", "00:1A:8A" to "Samsung", "00:1B:98" to "Samsung",
        "00:1C:43" to "Samsung", "00:1D:25" to "Samsung", "00:1E:7D" to "Samsung", "00:1E:E1" to "Samsung",
        "00:21:19" to "Samsung", "00:23:39" to "Samsung", "00:23:D6" to "Samsung", "00:24:54" to "Samsung",
        "00:26:37" to "Samsung", "08:D4:2B" to "Samsung", "10:D5:42" to "Samsung", "14:49:E0" to "Samsung",
        "18:3A:2D" to "Samsung", "1C:62:B8" to "Samsung", "20:D3:90" to "Samsung", "24:4B:81" to "Samsung",
        "28:98:7B" to "Samsung", "2C:AE:2B" to "Samsung", "30:CD:A7" to "Samsung", "34:23:BA" to "Samsung",
        "38:01:95" to "Samsung", "3C:5A:37" to "Samsung", "40:0E:85" to "Samsung", "44:4E:1A" to "Samsung",
        "48:44:F7" to "Samsung", "50:01:BB" to "Samsung", "54:40:AD" to "Samsung", "5C:0A:5B" to "Samsung",
        "60:6B:BD" to "Samsung", "6C:F3:73" to "Samsung", "70:F9:27" to "Samsung", "78:25:AD" to "Samsung",
        "84:25:DB" to "Samsung", "8C:F5:A3" to "Samsung", "94:35:0A" to "Samsung", "98:52:B1" to "Samsung",
        "A0:07:98" to "Samsung", "AC:36:13" to "Samsung", "B0:72:BF" to "Samsung", "BC:72:B1" to "Samsung",
        "C0:BD:D1" to "Samsung", "C8:BA:94" to "Samsung", "D0:22:BE" to "Samsung", "E4:7C:F9" to "Samsung",
        "F0:25:B7" to "Samsung", "F8:04:2E" to "Samsung", "FC:F1:36" to "Samsung",
        // Google
        "00:1A:11" to "Google", "08:9E:08" to "Google", "1C:F2:9A" to "Google", "20:DF:B9" to "Google",
        "30:FD:38" to "Google", "3C:28:6D" to "Google", "48:D6:D5" to "Google", "54:60:09" to "Google",
        "64:16:66" to "Google", "6C:AD:F8" to "Google", "70:3A:CB" to "Google", "78:D7:36" to "Google",
        "94:EB:2C" to "Google", "A4:77:33" to "Google", "BC:54:2F" to "Google", "D8:6C:63" to "Google",
        "F4:F5:D8" to "Google", "F4:F5:E8" to "Google",
        // Xiaomi / Redmi / POCO
        "00:9E:C8" to "Xiaomi", "0C:1D:AF" to "Xiaomi", "14:F6:5A" to "Xiaomi", "18:59:36" to "Xiaomi",
        "20:82:C0" to "Xiaomi", "28:6C:07" to "Xiaomi", "34:CE:00" to "Xiaomi", "38:A4:ED" to "Xiaomi",
        "50:8F:4C" to "Xiaomi", "58:44:98" to "Xiaomi", "64:B4:73" to "Xiaomi", "68:DF:DD" to "Xiaomi",
        "74:51:BA" to "Xiaomi", "78:11:DC" to "Xiaomi", "7C:49:EB" to "Xiaomi", "8C:BE:BE" to "Xiaomi",
        "98:FA:E3" to "Xiaomi", "A0:86:C6" to "Xiaomi", "AC:F7:F3" to "Xiaomi", "B0:E2:35" to "Xiaomi",
        "C4:0B:CB" to "Xiaomi", "D4:97:0B" to "Xiaomi", "F0:B4:29" to "Xiaomi", "F8:8F:CA" to "Xiaomi",
        // Huawei / Honor
        "00:18:82" to "Huawei", "00:1E:10" to "Huawei", "00:25:68" to "Huawei", "00:46:4B" to "Huawei",
        "04:B0:E7" to "Huawei", "04:C0:6F" to "Huawei", "04:F9:38" to "Huawei", "08:19:A6" to "Huawei",
        "0C:37:DC" to "Huawei", "10:1B:54" to "Huawei", "20:A6:80" to "Huawei", "24:09:95" to "Huawei",
        "28:31:52" to "Huawei", "30:D1:7E" to "Huawei", "34:CD:BE" to "Huawei", "40:4D:8E" to "Huawei",
        "48:46:FB" to "Huawei", "48:DB:50" to "Huawei", "5C:09:79" to "Huawei", "60:DE:44" to "Huawei",
        "70:72:3C" to "Huawei", "78:1D:BA" to "Huawei", "80:B6:86" to "Huawei", "88:28:B3" to "Huawei",
        "9C:28:EF" to "Huawei", "AC:CF:5C" to "Huawei", "CC:96:A0" to "Huawei", "E0:19:1D" to "Huawei",
        "E4:68:A3" to "Huawei", "F4:55:9C" to "Huawei",
        // OnePlus / Oppo / Vivo / Realme
        "94:65:2D" to "OnePlus", "C0:EE:FB" to "OnePlus", "2C:BE:EB" to "OnePlus", "38:78:17" to "OnePlus",
        "64:A2:F9" to "OnePlus", "AC:37:43" to "OnePlus",
        "00:1E:93" to "Oppo", "0C:B3:19" to "Oppo", "2C:5B:B8" to "Oppo", "44:D7:91" to "Oppo",
        "58:41:AC" to "Oppo", "6C:5A:B0" to "Oppo", "78:02:F8" to "Oppo", "94:D9:B3" to "Oppo",
        "A4:50:46" to "Oppo", "D4:50:80" to "Oppo",
        "00:27:15" to "Vivo", "18:83:31" to "Vivo", "3C:BD:D8" to "Vivo", "58:12:43" to "Vivo",
        "70:47:2E" to "Vivo", "84:A4:66" to "Vivo", "D0:55:56" to "Vivo",
        // Motorola / Lenovo
        "00:08:0E" to "Motorola", "00:0C:E5" to "Motorola", "00:11:AE" to "Motorola", "00:1A:1B" to "Motorola",
        "00:1E:8D" to "Motorola", "14:96:E5" to "Motorola", "18:2A:7B" to "Motorola", "20:3A:07" to "Motorola",
        "34:17:EB" to "Motorola", "3C:80:73" to "Motorola", "48:2C:A0" to "Motorola", "64:CC:2E" to "Motorola",
        "70:88:6B" to "Motorola", "84:10:0D" to "Motorola", "98:0C:82" to "Motorola",
        "00:06:1B" to "Lenovo", "00:1E:4F" to "Lenovo", "00:21:86" to "Lenovo", "04:7B:CB" to "Lenovo",
        "28:D2:44" to "Lenovo", "50:7B:9D" to "Lenovo", "54:EE:75" to "Lenovo", "60:6C:66" to "Lenovo",
        "70:72:0D" to "Lenovo", "98:FA:9B" to "Lenovo", "C8:5B:76" to "Lenovo",
        // Sony / Nokia / LG / HTC
        "00:01:4A" to "Sony", "00:13:A9" to "Sony", "00:1A:80" to "Sony", "00:24:BE" to "Sony",
        "30:75:12" to "Sony", "54:42:49" to "Sony", "78:C8:81" to "Sony", "AC:9B:0A" to "Sony",
        "FC:0F:E6" to "Sony",
        "00:15:2A" to "Nokia", "00:1F:5D" to "Nokia", "00:21:09" to "Nokia", "10:F1:F2" to "Nokia",
        "30:E3:7A" to "Nokia", "3C:36:E4" to "Nokia",
        "00:1C:62" to "LG Electronics", "00:1E:75" to "LG Electronics", "00:22:A9" to "LG Electronics",
        "10:68:3F" to "LG Electronics", "20:21:A5" to "LG Electronics", "34:4D:F7" to "LG Electronics",
        "58:A2:B5" to "LG Electronics", "64:89:9A" to "LG Electronics", "88:C9:D0" to "LG Electronics",
        "00:23:76" to "HTC", "18:87:96" to "HTC", "2C:8A:72" to "HTC", "64:A7:69" to "HTC",
        // PC / Networking / IoT Chipsets (Intel, Dell, HP, Microsoft, Espressif, RPi, Cisco, TP-Link, Netgear)
        "00:02:B3" to "Intel", "00:03:47" to "Intel", "00:0E:35" to "Intel", "00:13:02" to "Intel",
        "00:13:20" to "Intel", "00:15:00" to "Intel", "00:16:6F" to "Intel", "00:16:76" to "Intel",
        "00:1B:21" to "Intel", "00:1C:BF" to "Intel", "00:1D:E0" to "Intel", "00:1E:64" to "Intel",
        "00:1F:3B" to "Intel", "00:21:5C" to "Intel", "00:22:FA" to "Intel", "00:23:14" to "Intel",
        "00:24:D7" to "Intel", "00:27:10" to "Intel", "34:13:E8" to "Intel", "3C:F8:62" to "Intel",
        "48:51:B7" to "Intel", "5C:80:B6" to "Intel", "60:F6:77" to "Intel", "78:2B:CB" to "Intel",
        "8C:8D:28" to "Intel", "94:65:9C" to "Intel", "A4:C4:94" to "Intel", "B4:96:91" to "Intel",
        "00:14:22" to "Dell", "00:1A:A0" to "Dell", "00:21:70" to "Dell", "18:03:73" to "Dell",
        "24:B6:FD" to "Dell", "34:17:EB" to "Dell", "44:A8:42" to "Dell", "54:9F:35" to "Dell",
        "74:86:E2" to "Dell", "B0:83:FE" to "Dell", "D4:BE:D9" to "Dell", "F8:B1:56" to "Dell",
        "00:0B:CD" to "HP", "00:12:79" to "HP", "00:14:38" to "HP", "00:17:A4" to "HP",
        "00:1B:78" to "HP", "00:21:5A" to "HP", "00:23:7D" to "HP", "28:80:23" to "HP",
        "3C:52:82" to "HP", "5C:B9:01" to "HP", "74:46:A0" to "HP", "9C:8E:99" to "HP",
        "00:03:FF" to "Microsoft", "00:15:5D" to "Microsoft (Hyper-V)", "00:17:FA" to "Microsoft",
        "28:18:78" to "Microsoft", "3C:83:3E" to "Microsoft", "58:82:A8" to "Microsoft", "60:45:BD" to "Microsoft",
        "7C:1E:52" to "Microsoft", "C8:3F:26" to "Microsoft",
        "24:0A:C4" to "Espressif (ESP32/IoT)", "24:6F:28" to "Espressif (ESP32/IoT)", "30:AE:A4" to "Espressif (ESP32/IoT)",
        "3C:71:BF" to "Espressif (ESP32/IoT)", "3C:61:05" to "Espressif (ESP32/IoT)", "40:F5:20" to "Espressif (ESP32/IoT)",
        "48:3F:DA" to "Espressif (ESP32/IoT)", "5C:CF:7F" to "Espressif (ESP8266/IoT)", "60:01:94" to "Espressif (ESP8266/IoT)",
        "84:CC:A8" to "Espressif (ESP32/IoT)", "8C:AA:B5" to "Espressif (ESP32/IoT)", "A4:CF:12" to "Espressif (ESP32/IoT)",
        "AC:67:B2" to "Espressif (ESP32/IoT)", "B4:E6:2D" to "Espressif (ESP32/IoT)", "C4:4F:33" to "Espressif (ESP32/IoT)",
        "CC:50:E3" to "Espressif (ESP8266/IoT)", "EC:FA:BC" to "Espressif (ESP32/IoT)",
        "B8:27:EB" to "Raspberry Pi", "DC:A6:32" to "Raspberry Pi", "E4:5F:01" to "Raspberry Pi", "D8:3A:DD" to "Raspberry Pi",
        "00:1B:54" to "Cisco", "00:1C:58" to "Cisco", "00:23:04" to "Cisco", "00:26:0B" to "Cisco",
        "F4:CF:E2" to "Cisco/Meraki", "00:1D:71" to "TP-Link", "14:CC:20" to "TP-Link", "30:B5:C2" to "TP-Link",
        "50:C7:BF" to "TP-Link", "60:E3:27" to "TP-Link", "98:DA:C4" to "TP-Link", "AC:84:C6" to "TP-Link",
        "C0:25:E9" to "TP-Link", "EC:08:6B" to "TP-Link",
        "00:14:6C" to "Netgear", "20:0C:C8" to "Netgear", "28:C6:8E" to "Netgear", "A0:40:A0" to "Netgear",
        "C0:3F:0E" to "Netgear", "E0:46:9A" to "Netgear",
        "00:15:6D" to "Ubiquiti", "04:18:D6" to "Ubiquiti", "24:5A:4C" to "Ubiquiti", "44:D9:E7" to "Ubiquiti",
        "68:72:51" to "Ubiquiti", "74:83:C2" to "Ubiquiti", "78:8A:20" to "Ubiquiti", "F0:9F:C2" to "Ubiquiti",
        "08:00:27" to "Oracle VirtualBox", "00:50:56" to "VMware", "00:0C:29" to "VMware", "02:42:AC" to "Docker Container",
        "DA:A1:19" to "Google/Android Randomized", "6A:5E:04" to "Randomized Privacy MAC"
    )

    fun lookupVendor(mac: String): String {
        val normalized = IpNetworkUtils.normalizeMac(mac)
        if (!IpNetworkUtils.isValidMac(normalized)) return "Unknown"
        if (IpNetworkUtils.isRandomizedMac(normalized)) {
            val prefix = normalized.substring(0, 8)
            val known = OUI_MAP[prefix]
            return if (known != null) "$known (Private MAC)" else "Randomized / Private MAC"
        }
        val prefix = normalized.substring(0, 8)
        return OUI_MAP[prefix] ?: "Unknown Manufacturer"
    }
}
