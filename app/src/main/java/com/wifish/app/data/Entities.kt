package com.wifish.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "hotspot_profiles")
data class HotspotProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val ssid: String,
    val password: String,
    val securityMode: String,
    val hiddenSsid: Boolean,
    val band: String,
    val channel: Int,
    val countryCode: String,
    val wifiStandard: String,
    val channelWidthMhz: Int,
    val beaconInterval: Int,
    val maxClients: Int,
    val clientIsolation: Boolean,
    val gatewayIp: String,
    val subnetPrefix: Int,
    val dhcpStartIp: String,
    val dhcpEndIp: String,
    val dhcpLeaseTime: String,
    val primaryDns: String,
    val secondaryDns: String,
    val shareUpstreamInternet: Boolean,
    val macFilterMode: String,
    val provisioningMode: String,
    val captureWrongPasswords: Boolean,
    val captivePortalEnabled: Boolean,
    val captivePortalPasswordGate: Boolean,
    val captivePortalPort: Int,
    val captivePortalTitle: String,
    val autoBlockThreshold: Int,
    val autoStopMinutes: Int,
    val notifyOnNewClient: Boolean,
    val notifyOnWrongPassword: Boolean,
    val logProbeRequests: Boolean,
    val isActive: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "clients",
    indices = [Index(value = ["macAddress"], unique = true)]
)
data class ClientEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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
    val authStatus: String = "CONNECTED",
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

@Entity(
    tableName = "connection_attempts",
    indices = [Index(value = ["timestampMs"]), Index(value = ["macAddress"])]
)
data class ConnectionAttemptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long = System.currentTimeMillis(),
    val ssid: String = "",
    val macAddress: String = "",
    val ipAddress: String = "",
    val hostname: String = "",
    val vendor: String = "Unknown",
    val isRandomizedMac: Boolean = false,
    val deviceInfo: String = "",
    val attemptType: String,
    val reasonCode: Int? = null,
    val reasonDescription: String = "",
    val detailSummary: String = "",
    val rawLogLine: String = "",
    val rssiDbm: Int? = null,
    val source: String = "SYSTEM"
)

@Entity(
    tableName = "wrong_passwords",
    indices = [Index(value = ["timestampMs"]), Index(value = ["macAddress"])]
)
data class WrongPasswordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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
    val source: String,
    val failureReason: String = "",
    val attemptNumber: Int = 1,
    val wasAutoBlocked: Boolean = false,
    val rawEvidence: String = ""
)

@Entity(
    tableName = "mac_filter_rules",
    indices = [Index(value = ["macAddress", "ruleType"], unique = true)]
)
data class MacFilterRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val macAddress: String,
    val ruleType: String, // ALLOWLIST or BLOCKLIST
    val label: String = "",
    val reason: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "hotspot_events",
    indices = [Index(value = ["timestampMs"])]
)
data class HotspotEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long = System.currentTimeMillis(),
    val severity: String = "INFO",
    val tag: String = "WiFish",
    val message: String
)
