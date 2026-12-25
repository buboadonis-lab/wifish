package com.wifish.app

import com.wifish.app.engine.HostapdConfigGenerator
import com.wifish.app.model.HotspotConfig
import com.wifish.app.model.MacFilterMode
import com.wifish.app.model.MacFilterRule
import com.wifish.app.model.SecurityMode
import com.wifish.app.model.WifiBand
import com.wifish.app.model.WifiStandard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostapdConfigGeneratorTest {

    @Test
    fun generatesFullHostapdAndDnsmasqForWpa3Stealth5Ghz() {
        val cfg = HotspotConfig(
            ssid = "Stealth-5G",
            password = "StrongPass2026!",
            securityMode = SecurityMode.WPA2_WPA3_MIXED,
            hiddenSsid = true,
            band = WifiBand.BAND_5GHZ,
            channel = 36,
            countryCode = "US",
            wifiStandard = WifiStandard.WIFI6_AX,
            channelWidthMhz = 80,
            beaconInterval = 120,
            maxClients = 12,
            clientIsolation = true,
            gatewayIp = "192.168.50.1",
            subnetPrefix = 24,
            dhcpStartIp = "192.168.50.20",
            dhcpEndIp = "192.168.50.150",
            dhcpLeaseTime = "4h",
            primaryDns = "1.1.1.1",
            secondaryDns = "9.9.9.9",
            macFilterMode = MacFilterMode.BLOCKLIST
        )

        assertTrue("Expected valid config, got ${cfg.validate()}", cfg.validate().isEmpty())

        val hostapd = HostapdConfigGenerator.generateHostapdConf(cfg, "wlan1")
        assertTrue(hostapd.contains("ssid=Stealth-5G"))
        assertTrue(hostapd.contains("ignore_broadcast_ssid=1"))
        assertTrue(hostapd.contains("hw_mode=a"))
        assertTrue(hostapd.contains("channel=36"))
        assertTrue(hostapd.contains("wpa_key_mgmt=WPA-PSK SAE"))
        assertTrue(hostapd.contains("ap_isolate=1"))
        assertTrue(hostapd.contains("max_num_sta=12"))
        assertTrue(hostapd.contains("deny_mac_file="))
        assertTrue(hostapd.contains("ieee80211ax=1"))

        val dnsmasq = HostapdConfigGenerator.generateDnsmasqConf(cfg, "wlan1")
        assertTrue(dnsmasq.contains("dhcp-range=192.168.50.20,192.168.50.150,255.255.255.0,4h"))
        assertTrue(dnsmasq.contains("dhcp-option=3,192.168.50.1"))
        assertTrue(dnsmasq.contains("dhcp-option=6,1.1.1.1,9.9.9.9"))
        assertTrue(dnsmasq.contains("address=/#/192.168.50.1"))
    }

    @Test
    fun generatesMacAclListsAndDetectsInvalidConfig() {
        val rules = listOf(
            MacFilterRule(macAddress = "AA:BB:CC:DD:EE:FF", ruleType = MacFilterMode.ALLOWLIST),
            MacFilterRule(macAddress = "11:22:33:44:55:66", ruleType = MacFilterMode.BLOCKLIST)
        )
        val allowFile = HostapdConfigGenerator.generateMacListFile(rules, MacFilterMode.ALLOWLIST)
        val denyFile = HostapdConfigGenerator.generateMacListFile(rules, MacFilterMode.BLOCKLIST)
        assertEquals("aa:bb:cc:dd:ee:ff\n", allowFile)
        assertEquals("11:22:33:44:55:66\n", denyFile)

        val badCfg = HotspotConfig(
            ssid = "",
            password = "123",
            countryCode = "12",
            gatewayIp = "999.1.1.1",
            dhcpStartIp = "10.0.0.1",
            dhcpEndIp = "10.0.0.5"
        )
        val errors = badCfg.validate()
        assertTrue("Expected >= 4 errors, got $errors", errors.size >= 4)
    }
}
