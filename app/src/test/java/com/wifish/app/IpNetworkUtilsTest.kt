package com.wifish.app

import com.wifish.app.engine.IpNetworkUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IpNetworkUtilsTest {

    @Test
    fun ipv4ConversionAndValidation() {
        val ipInt = IpNetworkUtils.ipv4ToInt("192.168.50.1")
        assertTrue(ipInt != null)
        assertEquals("192.168.50.1", IpNetworkUtils.intToIpv4(ipInt!!))
        assertEquals(null, IpNetworkUtils.ipv4ToInt("256.1.1.1"))
        assertEquals(null, IpNetworkUtils.ipv4ToInt("192.168.1"))
        assertEquals(null, IpNetworkUtils.ipv4ToInt("abc"))
    }

    @Test
    fun subnetCalculationsWorkCorrectly() {
        assertEquals("255.255.255.0", IpNetworkUtils.prefixToSubnetMask(24))
        assertEquals("255.255.0.0", IpNetworkUtils.prefixToSubnetMask(16))
        assertEquals("192.168.50.0", IpNetworkUtils.networkAddress("192.168.50.42", 24))
        assertEquals("192.168.50.255", IpNetworkUtils.broadcastAddress("192.168.50.42", 24))
        assertTrue(IpNetworkUtils.sameSubnet("192.168.50.1", "192.168.50.200", 24))
        assertFalse(IpNetworkUtils.sameSubnet("192.168.50.1", "192.168.51.10", 24))
    }

    @Test
    fun macNormalizationAndRandomizedDetection() {
        assertEquals("AA:BB:CC:DD:EE:FF", IpNetworkUtils.normalizeMac("aa-bb-cc-dd-ee-ff"))
        assertTrue(IpNetworkUtils.isValidMac("3c:22:fb:11:22:33"))
        assertFalse(IpNetworkUtils.isValidMac("invalid-mac"))
        // Locally administered bit set (0x02 in first octet -> even/2 bit set: 0x02, 0x06, 0x8E, 0xDA)
        assertTrue(IpNetworkUtils.isRandomizedMac("8E:4B:29:11:CD:04"))
        assertTrue(IpNetworkUtils.isRandomizedMac("DA:A1:19:00:11:22"))
        // Universally administered Apple MAC (0x3C = 0011 1100 -> bit 1 is 0)
        assertFalse(IpNetworkUtils.isRandomizedMac("3C:22:FB:11:22:33"))
    }

    @Test
    fun parsesProcNetArpAndIpNeigh() {
        val procArp = """
            IP address       HW type     Flags       HW address            Mask     Device
            192.168.50.15    0x1         0x2         3c:22:fb:11:22:33     *        wlan1
            192.168.50.16    0x1         0x0         00:00:00:00:00:00     *        wlan1
        """.trimIndent()
        val entries = IpNetworkUtils.parseProcNetArp(procArp)
        assertEquals(1, entries.size)
        assertEquals("192.168.50.15", entries[0].ipAddress)
        assertEquals("3C:22:FB:11:22:33", entries[0].macAddress)
        assertEquals("wlan1", entries[0].deviceInterface)

        val neigh = """
            192.168.50.22 dev wlan1 lladdr 8e:4b:29:aa:bb:cc REACHABLE
            192.168.50.23 dev wlan1 FAILED
        """.trimIndent()
        val neighEntries = IpNetworkUtils.parseIpNeighOutput(neigh)
        assertEquals(1, neighEntries.size)
        assertEquals("192.168.50.22", neighEntries[0].ipAddress)
        assertEquals("8E:4B:29:AA:BB:CC", neighEntries[0].macAddress)
    }

    @Test
    fun subnetHostsEnumeratesUsableHostsWithinCap() {
        // /24 from a host address inside the subnet: network and broadcast excluded.
        val hosts24 = IpNetworkUtils.subnetHosts("192.168.43.1", 24)
        assertEquals(254, hosts24.size)
        assertEquals("192.168.43.1", hosts24.first())
        assertEquals("192.168.43.254", hosts24.last())

        // /30 has exactly two usable hosts.
        val hosts30 = IpNetworkUtils.subnetHosts("10.10.10.1", 30)
        assertEquals(listOf("10.10.10.1", "10.10.10.2"), hosts30)

        // Cap is honored for large subnets (ARP sweep never floods more than maxHosts).
        val capped = IpNetworkUtils.subnetHosts("192.168.0.1", 16, maxHosts = 50)
        assertEquals(50, capped.size)
        assertEquals("192.168.0.1", capped.first())
        assertEquals("192.168.0.50", capped.last())

        // Invalid input yields no hosts.
        assertTrue(IpNetworkUtils.subnetHosts("not-an-ip", 24).isEmpty())
    }
}
