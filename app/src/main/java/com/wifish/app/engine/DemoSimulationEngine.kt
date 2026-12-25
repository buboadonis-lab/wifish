package com.wifish.app.engine

import com.wifish.app.model.AttemptType
import com.wifish.app.model.ClientAuthStatus
import com.wifish.app.model.ConnectionAttempt
import com.wifish.app.model.EventSource
import com.wifish.app.model.HotspotConfig
import com.wifish.app.model.WrongPasswordRecord
import kotlin.random.Random

/**
 * Realistic Dry-Run / Lab Simulator that exercises the EXACT production parsing,
 * OUI fingerprinting, wrong-password tracking, and auto-block pipeline without needing
 * a second physical Wi-Fi device nearby.
 */
object DemoSimulationEngine {

    data class SimulatedScenario(
        val intruderMac: String,
        val intruderIp: String,
        val hostname: String,
        val userAgent: String,
        val wrongPasswordEntered: String,
        val hostapdLogLine: String
    )

    private val SAMPLE_SCENARIOS = listOf(
        SimulatedScenario(
            intruderMac = "3C:22:FB:8A:41:9E",
            intruderIp = "192.168.50.42",
            hostname = "Alex-iPhone",
            userAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1",
            wrongPasswordEntered = "password123",
            hostapdLogLine = "wlan0: WPA: 4-Way Handshake failed with 3c:22:fb:8a:41:9e reason=15"
        ),
        SimulatedScenario(
            intruderMac = "8E:4B:29:11:CD:04",
            intruderIp = "192.168.50.77",
            hostname = "Galaxy-S24-Ultra",
            userAgent = "Mozilla/5.0 (Linux; Android 14; SM-S928B Build/UP1A.231005.007) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
            wrongPasswordEntered = "12345678",
            hostapdLogLine = "wlan0: AP-STA-POSSIBLE-PSK-MISMATCH 8e:4b:29:11:cd:04 reason=15"
        ),
        SimulatedScenario(
            intruderMac = "F0:18:98:5B:12:C7",
            intruderIp = "192.168.50.105",
            hostname = "MacBook-Pro.local",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/127.0.0.0 Safari/537.36",
            wrongPasswordEntered = "admin2025!",
            hostapdLogLine = "wlan0: STA f0:18:98:5b:12:c7 IEEE 802.11: Michael MIC failure reason=14"
        ),
        SimulatedScenario(
            intruderMac = "24:6F:28:A1:7D:33",
            intruderIp = "192.168.50.118",
            hostname = "esp32-sensor-node",
            userAgent = "ESP32-HTTPClient/3.0",
            wrongPasswordEntered = "wifish123",
            hostapdLogLine = "wlan0: STA 24:6f:28:a1:7d:33 WPA: 4-Way Handshake failed reason=15"
        )
    )

    fun pickRandomScenario(gatewayIp: String): SimulatedScenario {
        val base = SAMPLE_SCENARIOS.random()
        val subnetPrefix = gatewayIp.substringBeforeLast('.', "192.168.50")
        val lastOctet = Random.nextInt(25, 220)
        return base.copy(intruderIp = "$subnetPrefix.$lastOctet")
    }

    fun createWrongPasswordRecord(
        config: HotspotConfig,
        scenario: SimulatedScenario,
        attemptNumber: Int,
        autoBlocked: Boolean
    ): WrongPasswordRecord {
        val fp = DeviceFingerprintAnalyzer.analyze(scenario.intruderMac, scenario.hostname, scenario.userAgent, -58)
        return WrongPasswordRecord(
            ssid = config.ssid,
            enteredPassword = scenario.wrongPasswordEntered,
            isPlaintextCaptured = true,
            macAddress = scenario.intruderMac,
            ipAddress = scenario.intruderIp,
            hostname = scenario.hostname,
            vendor = fp.vendor,
            isRandomizedMac = fp.isRandomizedMac,
            deviceInfo = "${fp.deviceType} · ${fp.osInfo}",
            userAgent = scenario.userAgent,
            source = EventSource.SIMULATOR,
            failureReason = "Incorrect Wi-Fi password entered during Captive Portal verification (attempt #$attemptNumber)",
            attemptNumber = attemptNumber,
            wasAutoBlocked = autoBlocked,
            rawEvidence = scenario.hostapdLogLine
        )
    }

    fun createHostapdWrongKeyAttempt(
        config: HotspotConfig,
        scenario: SimulatedScenario
    ): Pair<ConnectionAttempt, WrongPasswordRecord> {
        val parsed = HostapdLogParser.parseLogLine(scenario.hostapdLogLine, EventSource.HOSTAPD)
        val reasonCode = (parsed as? ParsedWifiEvent.WrongPasswordDetected)?.reasonCode ?: 15
        val reasonDesc = (parsed as? ParsedWifiEvent.WrongPasswordDetected)?.reasonDescription
            ?: HostapdLogParser.describeReasonCode(15)
        val fp = DeviceFingerprintAnalyzer.analyze(scenario.intruderMac, scenario.hostname, scenario.userAgent, -62)

        val attempt = ConnectionAttempt(
            ssid = config.ssid,
            macAddress = scenario.intruderMac,
            ipAddress = scenario.intruderIp,
            hostname = scenario.hostname,
            vendor = fp.vendor,
            isRandomizedMac = fp.isRandomizedMac,
            deviceInfo = "${fp.deviceType} · ${fp.osInfo}",
            attemptType = AttemptType.AUTH_FAILED_WRONG_PASSWORD,
            reasonCode = reasonCode,
            reasonDescription = reasonDesc,
            detailSummary = "Simulated hostapd wrong-password handshake failure ($reasonDesc)",
            rawLogLine = scenario.hostapdLogLine,
            rssiDbm = -62,
            source = EventSource.HOSTAPD
        )

        val wrongRecord = WrongPasswordRecord(
            ssid = config.ssid,
            enteredPassword = "[Encrypted WPA2/WPA3 4-Way Handshake Mismatch]",
            isPlaintextCaptured = false,
            macAddress = scenario.intruderMac,
            ipAddress = scenario.intruderIp,
            hostname = scenario.hostname,
            vendor = fp.vendor,
            isRandomizedMac = fp.isRandomizedMac,
            deviceInfo = "${fp.deviceType} · ${fp.osInfo}",
            userAgent = scenario.userAgent,
            source = EventSource.HOSTAPD,
            failureReason = reasonDesc,
            attemptNumber = 1,
            wasAutoBlocked = false,
            rawEvidence = scenario.hostapdLogLine
        )
        return attempt to wrongRecord
    }

    fun createNormalClientAttempt(config: HotspotConfig, gatewayIp: String): Triple<String, ConnectionAttempt, ClientAuthStatus> {
        val subnetPrefix = gatewayIp.substringBeforeLast('.', "192.168.50")
        val octet = Random.nextInt(15, 90)
        val mac = "A4:83:E7:${Random.nextInt(10, 99)}:${Random.nextInt(10, 99)}:${Random.nextInt(10, 99)}".uppercase()
        val ip = "$subnetPrefix.$octet"
        val host = "MyPhone-$octet"
        val fp = DeviceFingerprintAnalyzer.analyze(mac, host, "Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X)", -49)
        val attempt = ConnectionAttempt(
            ssid = config.ssid,
            macAddress = mac,
            ipAddress = ip,
            hostname = host,
            vendor = fp.vendor,
            isRandomizedMac = fp.isRandomizedMac,
            deviceInfo = "${fp.deviceType} · ${fp.osInfo}",
            attemptType = AttemptType.AUTH_SUCCESS,
            reasonDescription = "Client authenticated and joined hotspot",
            detailSummary = "Authorized client joined on ${config.band.label}",
            rssiDbm = -49,
            source = EventSource.SIMULATOR
        )
        return Triple(ip, attempt, ClientAuthStatus.AUTHORIZED)
    }
}
