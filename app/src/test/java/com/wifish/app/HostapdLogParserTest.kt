package com.wifish.app

import com.wifish.app.engine.HostapdLogParser
import com.wifish.app.engine.ParsedWifiEvent
import com.wifish.app.model.AttemptType
import com.wifish.app.model.EventSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostapdLogParserTest {

    @Test
    fun detectsWrongPasswordAnd4WayHandshakeFailures() {
        val line1 = "1798186000.123 wlan0: WPA: 4-Way Handshake failed with aa:bb:cc:11:22:33 reason=15"
        val parsed1 = HostapdLogParser.parseLogLine(line1, EventSource.HOSTAPD)
        assertTrue(parsed1 is ParsedWifiEvent.WrongPasswordDetected)
        val wrong1 = parsed1 as ParsedWifiEvent.WrongPasswordDetected
        assertEquals("AA:BB:CC:11:22:33", wrong1.macAddress)
        assertEquals(15, wrong1.reasonCode)

        val line2 = "hostapd: AP-STA-POSSIBLE-PSK-MISMATCH 8e:4b:29:11:cd:04"
        val parsed2 = HostapdLogParser.parseLogLine(line2, EventSource.LOGCAT)
        assertTrue(parsed2 is ParsedWifiEvent.WrongPasswordDetected)
        assertEquals("8E:4B:29:11:CD:04", (parsed2 as ParsedWifiEvent.WrongPasswordDetected).macAddress)

        val line3 = "wlan0: STA f0:18:98:5b:12:c7 IEEE 802.11: Michael MIC failure reason=14"
        val parsed3 = HostapdLogParser.parseLogLine(line3, EventSource.HOSTAPD)
        assertTrue(parsed3 is ParsedWifiEvent.WrongPasswordDetected)
        assertEquals(14, (parsed3 as ParsedWifiEvent.WrongPasswordDetected).reasonCode)
    }

    @Test
    fun detectsConnectedDisconnectedProbeAndDhcpEvents() {
        val conn = HostapdLogParser.parseLogLine("AP-STA-CONNECTED 3c:22:fb:8a:41:9e")
        assertTrue(conn is ParsedWifiEvent.ClientConnected)
        assertEquals("3C:22:FB:8A:41:9E", (conn as ParsedWifiEvent.ClientConnected).macAddress)

        val disc = HostapdLogParser.parseLogLine("AP-STA-DISCONNECTED 3c:22:fb:8a:41:9e reason=3")
        assertTrue(disc is ParsedWifiEvent.ClientDisconnected)
        assertEquals(3, (disc as ParsedWifiEvent.ClientDisconnected).reasonCode)

        val probe = HostapdLogParser.parseLogLine("Probe Request from 12:34:56:78:9a:bc SSID 'HomeWiFi' rssi=-61")
        assertTrue(probe is ParsedWifiEvent.ProbeRequestEvent)
        assertEquals("HomeWiFi", (probe as ParsedWifiEvent.ProbeRequestEvent).probedSsid)
        assertEquals(-61, probe.rssiDbm)

        val blocked = HostapdLogParser.parseLogLine("wlan0: STA 11:22:33:44:55:66 association denied by MAC ACL")
        assertTrue(blocked is ParsedWifiEvent.AssociationAttempt)
        assertEquals(AttemptType.BLOCKED_BY_MAC_FILTER, (blocked as ParsedWifiEvent.AssociationAttempt).attemptType)
    }

    @Test
    fun detectsModernSoftApManagerAndPairwiseHandshakeFailures() {
        // Real hostapd -dd phrasing for a wrong passphrase.
        val pairwise = HostapdLogParser.parseLogLine(
            "wlan0: STA aa:bb:cc:11:22:33 WPA: pairwise key handshake failed (PSKWrong?) reason=15"
        )
        assertTrue(pairwise is ParsedWifiEvent.WrongPasswordDetected)
        assertEquals(15, (pairwise as ParsedWifiEvent.WrongPasswordDetected).reasonCode)

        // Android SoftApManager / WifiService logcat phrasings on stock ROMs.
        val softApAuthFail = HostapdLogParser.parseLogLine(
            "SoftApManager: Authentication failed for station 8e:4b:29:11:cd:04"
        )
        assertTrue(softApAuthFail is ParsedWifiEvent.WrongPasswordDetected)
        assertEquals("8E:4B:29:11:CD:04", (softApAuthFail as ParsedWifiEvent.WrongPasswordDetected).macAddress)

        val pskMismatchSpaced = HostapdLogParser.parseLogLine(
            "hostapd: wlan0: AP-STA-POSSIBLE-PSK-MISMATCH 3c:22:fb:8a:41:9e"
        )
        assertTrue(pskMismatchSpaced is ParsedWifiEvent.WrongPasswordDetected)

        // Successful SoftApManager association line must NOT be treated as a failure.
        val connected = HostapdLogParser.parseLogLine(
            "SoftApManager: Station 3c:22:fb:8a:41:9e connected"
        )
        assertTrue(connected is ParsedWifiEvent.AssociationAttempt)
        assertEquals(
            AttemptType.AUTH_SUCCESS,
            (connected as ParsedWifiEvent.AssociationAttempt).attemptType
        )
    }

    @Test
    fun parsesDumpsysWifiConnectedStations() {
        val dumpsys = """
            SoftApManager:
              mConnectedStations: [WifiClient{mMacAddress=3c:22:fb:8a:41:9e,mApInstanceIdentifier=wlan1}]
              WifiClient{mMacAddress=8e:4b:29:11:cd:04,mApInstanceIdentifier=wlan1}
              WifiClient{mMacAddress=3c:22:fb:8a:41:9e,mApInstanceIdentifier=wlan1}
              WifiClient{mMacAddress=ff:ff:ff:ff:ff:ff,mApInstanceIdentifier=wlan1}
        """.trimIndent()
        val macs = HostapdLogParser.parseDumpsysWifiStations(dumpsys)
        // Duplicates and broadcast MAC removed.
        assertEquals(listOf("3C:22:FB:8A:41:9E", "8E:4B:29:11:CD:04"), macs)
    }

    @Test
    fun parsesHostapdCliAllStaOutput() {
        val sample = """
            3c:22:fb:8a:41:9e
            flags=[AUTHENTICATED][ASSOCIATED][AUTHORIZED]
            signal=-54
            rx_bytes=148200
            tx_bytes=89210
            connected_time=135
            inactive_msec=120
            freq=2437
        """.trimIndent()
        val stas = HostapdLogParser.parseAllStaOutput(sample)
        assertEquals(1, stas.size)
        assertEquals("3C:22:FB:8A:41:9E", stas[0].macAddress)
        assertEquals(-54, stas[0].rssiDbm)
        assertEquals(148200L, stas[0].rxBytes)
        assertTrue(stas[0].authorized)
        assertEquals(2437, stas[0].frequencyMhz)
    }

    @Test
    fun detectsSaeHandshakeTimeoutAndAssocReject() {
        val sae = HostapdLogParser.parseLogLine(
            "wlan0: STA aa:bb:cc:11:22:33 SAE: authentication failed"
        )
        assertTrue(sae is ParsedWifiEvent.WrongPasswordDetected)
        assertEquals("AA:BB:CC:11:22:33", (sae as ParsedWifiEvent.WrongPasswordDetected).macAddress)

        val hsTimeout = HostapdLogParser.parseLogLine(
            "hostapd: wlan1: STA 8e:4b:29:11:cd:04 WPA: 4-Way Handshake timeout"
        )
        assertTrue(hsTimeout is ParsedWifiEvent.WrongPasswordDetected)

        val reject = HostapdLogParser.parseLogLine(
            "wlan0: STA 3c:22:fb:8a:41:9e CTRL-EVENT-ASSOC-REJECT status_code=30"
        )
        assertTrue(reject is ParsedWifiEvent.AssociationAttempt)
        assertEquals(
            AttemptType.BLOCKED_BY_MAC_FILTER,
            (reject as ParsedWifiEvent.AssociationAttempt).attemptType
        )
    }

    @Test
    fun relevanceFilterKeepsWifiLinesAndDropsNoise() {
        assertTrue(
            HostapdLogParser.isPotentiallyRelevantLogLine(
                "SoftApManager: Authentication failed for station aa:bb:cc:11:22:33"
            )
        )
        assertTrue(
            HostapdLogParser.isPotentiallyRelevantLogLine(
                "hostapd: wlan1: STA 8e:4b:29:11:cd:04 WPA: 4-Way Handshake timeout"
            )
        )
        assertTrue(
            !HostapdLogParser.isPotentiallyRelevantLogLine("SomeRandomApp: user tapped a button")
        )
    }
}
