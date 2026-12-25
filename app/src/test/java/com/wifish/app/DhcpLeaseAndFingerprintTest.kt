package com.wifish.app

import com.wifish.app.engine.DeviceFingerprintAnalyzer
import com.wifish.app.engine.DhcpLeaseParser
import com.wifish.app.engine.OuiDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DhcpLeaseAndFingerprintTest {

    @Test
    fun parsesDnsmasqLeases() {
        val content = """
            1798190000 3c:22:fb:8a:41:9e 192.168.50.22 Alex-iPhone 01:3c:22:fb:8a:41:9e
            1798190500 8e:4b:29:11:cd:04 192.168.50.33 * *
        """.trimIndent()
        val leases = DhcpLeaseParser.parseDnsmasqLeases(content)
        assertEquals(2, leases.size)
        assertEquals("Alex-iPhone", leases[0].hostname)
        assertEquals("3C:22:FB:8A:41:9E", leases[0].macAddress)
        assertEquals("192.168.50.33", leases[1].ipAddress)
        assertEquals("", leases[1].hostname)
    }

    @Test
    fun fingerprintsVendorsAndUserAgents() {
        assertEquals("Apple", OuiDatabase.lookupVendor("3C:22:FB:11:22:33"))
        assertEquals("Samsung", OuiDatabase.lookupVendor("F0:25:B7:11:22:33"))
        assertTrue(OuiDatabase.lookupVendor("8E:4B:29:11:CD:04").contains("Randomized"))

        val iosFp = DeviceFingerprintAnalyzer.analyze(
            macAddress = "3C:22:FB:11:22:33",
            hostname = "Johns-iPhone",
            userAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 Version/17.5 Mobile/15E148 Safari/604.1",
            rssiDbm = -52
        )
        assertEquals("Apple", iosFp.vendor)
        assertTrue(iosFp.deviceType.contains("iPhone"))
        assertTrue(iosFp.osInfo.contains("iOS 17.5"))
        assertTrue(iosFp.osInfo.contains("Safari"))
        assertTrue(iosFp.signalStrengthLabel.contains("Excellent"))
    }
}
