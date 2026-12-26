package com.wifish.app.data

import android.content.Context
import com.wifish.app.engine.DeviceFingerprintAnalyzer
import com.wifish.app.engine.IpNetworkUtils
import com.wifish.app.model.AttemptType
import com.wifish.app.model.ClientAuthStatus
import com.wifish.app.model.ConnectedClient
import com.wifish.app.model.ConnectionAttempt
import com.wifish.app.model.EventSeverity
import com.wifish.app.model.EventSource
import com.wifish.app.model.HotspotConfig
import com.wifish.app.model.HotspotEvent
import com.wifish.app.model.HotspotProfile
import com.wifish.app.model.MacFilterMode
import com.wifish.app.model.MacFilterRule
import com.wifish.app.model.SecurityMode
import com.wifish.app.model.WifiBand
import com.wifish.app.model.WifiStandard
import com.wifish.app.model.WrongPasswordRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HotspotRepository(context: Context) {

    private val db = WiFishDatabase.getInstance(context)

    val profiles: Flow<List<HotspotProfile>> = db.hotspotProfileDao().observeAll().map { list ->
        list.map { it.toModel() }
    }

    val clients: Flow<List<ConnectedClient>> = db.clientDao().observeAll().map { list ->
        list.map { it.toModel() }
    }

    val recentAttempts: Flow<List<ConnectionAttempt>> = db.connectionAttemptDao().observeRecent(500).map { list ->
        list.map { it.toModel() }
    }

    val recentWrongPasswords: Flow<List<WrongPasswordRecord>> = db.wrongPasswordDao().observeRecent(500).map { list ->
        list.map { it.toModel() }
    }

    val macRules: Flow<List<MacFilterRule>> = db.macFilterRuleDao().observeAll().map { list ->
        list.map { it.toModel() }
    }

    val recentEvents: Flow<List<HotspotEvent>> = db.hotspotEventDao().observeRecent(500).map { list ->
        list.map { it.toModel() }
    }

    val onlineClientCount: Flow<Int> = db.clientDao().observeOnlineCount()
    val blockedClientCount: Flow<Int> = db.clientDao().observeBlockedCount()
    val totalAttemptCount: Flow<Int> = db.connectionAttemptDao().observeTotalCount()
    val totalWrongPasswordCount: Flow<Int> = db.wrongPasswordDao().observeTotalCount()

    suspend fun ensureDefaultProfilesSeeded() = withContext(Dispatchers.IO) {
        if (db.hotspotProfileDao().count() == 0) {
            val defaults = listOf(
                HotspotConfig(
                    profileName = "Default Secure Hotspot",
                    ssid = "WiFish-Hotspot",
                    password = "WiFish2026!",
                    securityMode = SecurityMode.WPA2_PSK,
                    band = WifiBand.BAND_2GHZ,
                    channel = 6,
                    hiddenSsid = false,
                    captivePortalEnabled = true,
                    // Gate OFF by default on WPA: wrong Wi-Fi passwords never reach the
                    // portal (they fail association first), so a gate here only blocks
                    // legitimate WPA clients behind a redundant prompt.
                    captivePortalPasswordGate = false,
                    autoBlockThreshold = 3
                ) to true,
                HotspotConfig(
                    profileName = "WPA3 Stealth 5GHz",
                    ssid = "Stealth-5G",
                    password = "UltraSecure#5G26",
                    securityMode = SecurityMode.WPA2_WPA3_MIXED,
                    hiddenSsid = true,
                    band = WifiBand.BAND_5GHZ,
                    channel = 36,
                    wifiStandard = WifiStandard.WIFI6_AX,
                    channelWidthMhz = 80,
                    clientIsolation = true,
                    captivePortalEnabled = false,
                    captivePortalPasswordGate = false,
                    autoBlockThreshold = 3
                ) to false,
                HotspotConfig(
                    profileName = "Audited Guest Portal",
                    ssid = "Guest-Access-Portal",
                    password = "GuestPass2026!",
                    securityMode = SecurityMode.OPEN,
                    band = WifiBand.BAND_2GHZ,
                    channel = 11,
                    captivePortalEnabled = true,
                    captivePortalPasswordGate = true,
                    captivePortalTitle = "Guest Network Access",
                    autoBlockThreshold = 3,
                    maxClients = 10
                ) to false,
                HotspotConfig(
                    profileName = "Isolated Lab AP",
                    ssid = "Lab-Secure-AP",
                    password = "LabAudit#2026",
                    securityMode = SecurityMode.WPA2_PSK,
                    band = WifiBand.BAND_2GHZ,
                    channel = 1,
                    gatewayIp = "10.10.10.1",
                    subnetPrefix = 24,
                    dhcpStartIp = "10.10.10.20",
                    dhcpEndIp = "10.10.10.120",
                    clientIsolation = true,
                    shareUpstreamInternet = false,
                    captivePortalEnabled = true,
                    captivePortalPasswordGate = true,
                    autoBlockThreshold = 5
                ) to false
            )
            defaults.forEach { (cfg, active) ->
                val id = db.hotspotProfileDao().insert(cfg.toEntity(isActive = active))
                if (active) {
                    db.hotspotProfileDao().clearActiveFlags()
                    db.hotspotProfileDao().setActive(id)
                }
            }
        }

        // Password-capture honeypot profile (OPEN network + portal password gate).
        // This is the only mode in which plaintext incorrect passwords can be captured
        // on non-root Android, because the portal itself acts as the lock: clients join
        // the open SSID first, then must enter the password on the portal page.
        // Seeded for existing installs too (name-checked, never overwrites user edits).
        val existingNames = db.hotspotProfileDao().observeAll().first().map { it.name }
        if (existingNames.none { it.equals("Password-Capture Honeypot", ignoreCase = true) }) {
            db.hotspotProfileDao().insert(
                HotspotConfig(
                    profileName = "Password-Capture Honeypot",
                    ssid = "WiFish-Guest",
                    password = "WiFish2026!",
                    securityMode = SecurityMode.OPEN,
                    band = WifiBand.BAND_2GHZ,
                    channel = 11,
                    captivePortalEnabled = true,
                    captivePortalPasswordGate = true,
                    captivePortalTitle = "WiFish Guest Access",
                    captivePortalPort = 80,
                    // Recorder mode never auto-blocks: every entry must be recorded.
                    autoBlockThreshold = 0,
                    maxClients = 10
                ).toEntity(isActive = false)
            )
        }
    }

    suspend fun getActiveConfig(): HotspotConfig = withContext(Dispatchers.IO) {
        val active = db.hotspotProfileDao().getActive()
        if (active != null) {
            active.toModel().config
        } else {
            ensureDefaultProfilesSeeded()
            db.hotspotProfileDao().getActive()?.toModel()?.config ?: HotspotConfig()
        }
    }

    suspend fun getProfileByName(name: String): HotspotProfile? = withContext(Dispatchers.IO) {
        db.hotspotProfileDao().observeAll().first()
            .firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?.toModel()
    }

    suspend fun saveConfigAsActive(config: HotspotConfig, forceNewProfile: Boolean = false): Long = withContext(Dispatchers.IO) {
        val targetId = if (!forceNewProfile && config.profileId > 0L) config.profileId else 0L
        val entity = config.copy(profileId = targetId).toEntity(isActive = true)
        val newId = db.hotspotProfileDao().insert(entity)
        db.hotspotProfileDao().clearActiveFlags()
        db.hotspotProfileDao().setActive(newId)
        newId
    }

    suspend fun selectProfile(profileId: Long): HotspotConfig? = withContext(Dispatchers.IO) {
        db.hotspotProfileDao().clearActiveFlags()
        db.hotspotProfileDao().setActive(profileId)
        db.hotspotProfileDao().getActive()?.toModel()?.config
    }

    suspend fun deleteProfile(profileId: Long) = withContext(Dispatchers.IO) {
        db.hotspotProfileDao().deleteById(profileId)
        ensureDefaultProfilesSeeded()
    }

    suspend fun upsertClientSeen(
        macAddress: String,
        ipAddress: String = "",
        hostname: String = "",
        userAgent: String = "",
        rssiDbm: Int? = null,
        frequencyMhz: Int? = null,
        channel: Int? = null,
        authStatus: ClientAuthStatus = ClientAuthStatus.CONNECTED,
        portalAuthorized: Boolean? = null,
        incrementConnection: Boolean = false,
        incrementFailedAuth: Boolean = false,
        incrementWrongPassword: Boolean = false,
        customVendor: String? = null
    ): ClientEntity = withContext(Dispatchers.IO) {
        val normMac = IpNetworkUtils.normalizeMac(macAddress)
        val now = System.currentTimeMillis()
        val existing = if (normMac.isNotBlank()) {
            db.clientDao().getByMac(normMac)
        } else if (ipAddress.isNotBlank()) {
            db.clientDao().getByIp(ipAddress)
        } else null

        val effectiveMac = when {
            normMac.isNotBlank() -> normMac
            existing != null -> existing.macAddress
            ipAddress.isNotBlank() -> "IP:${ipAddress}"
            else -> "UNKNOWN"
        }
        val effectiveIp = ipAddress.ifBlank { existing?.ipAddress.orEmpty() }
        val effectiveHost = hostname.ifBlank { existing?.hostname.orEmpty() }
        val effectiveUa = userAgent.ifBlank { existing?.userAgent.orEmpty() }
        val fp = DeviceFingerprintAnalyzer.analyze(effectiveMac, effectiveHost, effectiveUa, rssiDbm ?: existing?.rssiDbm)

        val isRuleBlocked = isMacBlockedByRule(effectiveMac)
        val wasManuallyBlocked = existing?.isManuallyBlocked == true || isRuleBlocked

        val resolvedStatus = when {
            wasManuallyBlocked -> ClientAuthStatus.BLOCKED
            portalAuthorized == true -> ClientAuthStatus.AUTHORIZED
            existing?.portalAuthorized == true -> ClientAuthStatus.AUTHORIZED
            else -> authStatus
        }

        val entity = if (existing != null) {
            existing.copy(
                ipAddress = effectiveIp,
                hostname = effectiveHost,
                vendor = customVendor ?: fp.vendor,
                deviceType = fp.deviceType,
                osInfo = fp.osInfo,
                userAgent = effectiveUa,
                isRandomizedMac = fp.isRandomizedMac,
                rssiDbm = rssiDbm ?: existing.rssiDbm,
                frequencyMhz = frequencyMhz ?: existing.frequencyMhz,
                channel = channel ?: existing.channel,
                authStatus = resolvedStatus.name,
                isOnline = !wasManuallyBlocked,
                portalAuthorized = portalAuthorized ?: existing.portalAuthorized,
                isManuallyBlocked = wasManuallyBlocked,
                lastSeenMs = now,
                totalConnections = existing.totalConnections + if (incrementConnection) 1 else 0,
                failedAuthCount = existing.failedAuthCount + if (incrementFailedAuth) 1 else 0,
                wrongPasswordCount = existing.wrongPasswordCount + if (incrementWrongPassword) 1 else 0
            )
        } else {
            ClientEntity(
                macAddress = effectiveMac,
                ipAddress = effectiveIp,
                hostname = effectiveHost,
                vendor = customVendor ?: fp.vendor,
                deviceType = fp.deviceType,
                osInfo = fp.osInfo,
                userAgent = effectiveUa,
                isRandomizedMac = fp.isRandomizedMac,
                rssiDbm = rssiDbm,
                frequencyMhz = frequencyMhz,
                channel = channel,
                authStatus = resolvedStatus.name,
                isOnline = !wasManuallyBlocked,
                portalAuthorized = portalAuthorized == true,
                isManuallyBlocked = wasManuallyBlocked,
                firstSeenMs = now,
                lastSeenMs = now,
                totalConnections = 1,
                failedAuthCount = if (incrementFailedAuth) 1 else 0,
                wrongPasswordCount = if (incrementWrongPassword) 1 else 0
            )
        }
        db.clientDao().insert(entity)
        entity
    }

    suspend fun updateClientStatusOnline(macAddress: String, isOnline: Boolean) = withContext(Dispatchers.IO) {
        db.clientDao().setOnline(IpNetworkUtils.normalizeMac(macAddress), isOnline, System.currentTimeMillis())
    }

    suspend fun markAllClientsOffline() = withContext(Dispatchers.IO) {
        db.clientDao().markAllOffline()
    }

    suspend fun authorizeClientMac(macAddress: String) = withContext(Dispatchers.IO) {
        db.clientDao().authorizeByMac(IpNetworkUtils.normalizeMac(macAddress), System.currentTimeMillis())
    }

    suspend fun revokeClientAuthorization(macAddress: String) = withContext(Dispatchers.IO) {
        db.clientDao().revokeAuthorizationByMac(IpNetworkUtils.normalizeMac(macAddress), System.currentTimeMillis())
    }

    suspend fun setClientBlocked(macAddress: String, blocked: Boolean, reason: String = "Blocked by administrator") = withContext(Dispatchers.IO) {
        val norm = IpNetworkUtils.normalizeMac(macAddress)
        db.clientDao().setBlocked(norm, blocked)
        if (IpNetworkUtils.isValidMac(norm)) {
            if (blocked) {
                db.macFilterRuleDao().insert(
                    MacFilterRuleEntity(
                        macAddress = norm,
                        ruleType = MacFilterMode.BLOCKLIST.name,
                        reason = reason
                    )
                )
            } else {
                val rule = db.macFilterRuleDao().getByMac(norm)
                if (rule != null && rule.ruleType == MacFilterMode.BLOCKLIST.name) {
                    db.macFilterRuleDao().delete(rule)
                }
            }
        }
    }

    suspend fun updateClientLabel(macAddress: String, label: String, notes: String) = withContext(Dispatchers.IO) {
        db.clientDao().updateLabelAndNotes(IpNetworkUtils.normalizeMac(macAddress), label.trim(), notes.trim())
    }

    suspend fun deleteClient(clientId: Long) = withContext(Dispatchers.IO) {
        db.clientDao().deleteById(clientId)
    }

    suspend fun clearAllClients() = withContext(Dispatchers.IO) {
        db.clientDao().clearAll()
    }

    suspend fun recordConnectionAttempt(attempt: ConnectionAttempt): Long = withContext(Dispatchers.IO) {
        db.connectionAttemptDao().insert(attempt.toEntity())
    }

    suspend fun clearAllAttempts() = withContext(Dispatchers.IO) {
        db.connectionAttemptDao().clearAll()
    }

    suspend fun recordWrongPassword(record: WrongPasswordRecord): Long = withContext(Dispatchers.IO) {
        db.wrongPasswordDao().insert(record.toEntity())
    }

    suspend fun countWrongPasswordsFor(macAddress: String, ipAddress: String): Int = withContext(Dispatchers.IO) {
        db.wrongPasswordDao().countForOffender(IpNetworkUtils.normalizeMac(macAddress), ipAddress)
    }

    suspend fun deleteWrongPassword(id: Long) = withContext(Dispatchers.IO) {
        db.wrongPasswordDao().deleteById(id)
    }

    suspend fun clearAllWrongPasswords() = withContext(Dispatchers.IO) {
        db.wrongPasswordDao().clearAll()
    }

    suspend fun addMacRule(macAddress: String, ruleType: MacFilterMode, label: String, reason: String): Result<Unit> = withContext(Dispatchers.IO) {
        val norm = IpNetworkUtils.normalizeMac(macAddress)
        if (!IpNetworkUtils.isValidMac(norm)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid MAC address format. Use AA:BB:CC:DD:EE:FF."))
        }
        if (IpNetworkUtils.isBroadcastOrZeroMac(norm)) {
            return@withContext Result.failure(IllegalArgumentException("Broadcast/zero MAC cannot be added."))
        }
        db.macFilterRuleDao().insert(
            MacFilterRuleEntity(
                macAddress = norm,
                ruleType = ruleType.name,
                label = label.trim(),
                reason = reason.trim()
            )
        )
        if (ruleType == MacFilterMode.BLOCKLIST) {
            db.clientDao().setBlocked(norm, true)
        } else if (ruleType == MacFilterMode.ALLOWLIST) {
            db.clientDao().setBlocked(norm, false)
        }
        Result.success(Unit)
    }

    suspend fun deleteMacRule(ruleId: Long) = withContext(Dispatchers.IO) {
        db.macFilterRuleDao().deleteById(ruleId)
    }

    suspend fun getMacRulesByType(ruleType: MacFilterMode): List<MacFilterRule> = withContext(Dispatchers.IO) {
        db.macFilterRuleDao().getByType(ruleType.name).map { it.toModel() }
    }

    suspend fun isMacBlockedByRule(macAddress: String): Boolean = withContext(Dispatchers.IO) {
        if (macAddress.isBlank()) return@withContext false
        val norm = IpNetworkUtils.normalizeMac(macAddress)
        if (!IpNetworkUtils.isValidMac(norm)) return@withContext false
        val rule = db.macFilterRuleDao().getByMac(norm)
        if (rule != null && rule.ruleType == MacFilterMode.BLOCKLIST.name) return@withContext true
        val client = db.clientDao().getByMac(norm)
        client?.isManuallyBlocked == true || client?.authStatus == ClientAuthStatus.BLOCKED.name
    }

    suspend fun logEvent(severity: EventSeverity, tag: String, message: String) = withContext(Dispatchers.IO) {
        db.hotspotEventDao().insert(
            HotspotEventEntity(
                severity = severity.name,
                tag = tag,
                message = message
            )
        )
    }

    suspend fun clearAllEvents() = withContext(Dispatchers.IO) {
        db.hotspotEventDao().clearAll()
    }

    suspend fun clearAllLogsAndAlerts() = withContext(Dispatchers.IO) {
        db.connectionAttemptDao().clearAll()
        db.wrongPasswordDao().clearAll()
        db.hotspotEventDao().clearAll()
    }

    suspend fun exportLogsAsJson(): String = withContext(Dispatchers.IO) {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val root = JSONObject()
        root.put("app", "WiFish")
        root.put("exportedAt", dateFmt.format(Date()))

        val clientsArr = JSONArray()
        val activeClients = getAllClientsSnapshot()
        activeClients.forEach { c ->
            clientsArr.put(JSONObject().apply {
                put("mac", c.macAddress)
                put("ip", c.ipAddress)
                put("hostname", c.hostname)
                put("vendor", c.vendor)
                put("deviceType", c.deviceType)
                put("osInfo", c.osInfo)
                put("randomizedMac", c.isRandomizedMac)
                put("authStatus", c.authStatus.name)
                put("wrongPasswordCount", c.wrongPasswordCount)
                put("lastSeen", dateFmt.format(Date(c.lastSeenMs)))
            })
        }
        root.put("clients", clientsArr)

        val wrongArr = JSONArray()
        val wrongList = getAllWrongPasswordsSnapshot()
        wrongList.forEach { w ->
            wrongArr.put(JSONObject().apply {
                put("timestamp", dateFmt.format(Date(w.timestampMs)))
                put("ssid", w.ssid)
                put("enteredPassword", w.enteredPassword)
                put("isPlaintextCaptured", w.isPlaintextCaptured)
                put("mac", w.macAddress)
                put("ip", w.ipAddress)
                put("hostname", w.hostname)
                put("vendor", w.vendor)
                put("deviceInfo", w.deviceInfo)
                put("source", w.source.name)
                put("failureReason", w.failureReason)
                put("wasAutoBlocked", w.wasAutoBlocked)
            })
        }
        root.put("wrongPasswordAttempts", wrongArr)
        root.toString(2)
    }

    suspend fun exportLogsAsCsv(): String = withContext(Dispatchers.IO) {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        sb.appendLine("section,timestamp,mac,ip,hostname,vendor,type_or_password,details,source")
        getAllWrongPasswordsSnapshot().forEach { w ->
            sb.appendLine(
                listOf(
                    "WRONG_PASSWORD",
                    dateFmt.format(Date(w.timestampMs)),
                    csvEscape(w.macAddress),
                    csvEscape(w.ipAddress),
                    csvEscape(w.hostname),
                    csvEscape(w.vendor),
                    csvEscape(w.enteredPassword),
                    csvEscape(w.failureReason),
                    w.source.name
                ).joinToString(",")
            )
        }
        getAllAttemptsSnapshot().forEach { a ->
            sb.appendLine(
                listOf(
                    "ATTEMPT",
                    dateFmt.format(Date(a.timestampMs)),
                    csvEscape(a.macAddress),
                    csvEscape(a.ipAddress),
                    csvEscape(a.hostname),
                    csvEscape(a.vendor),
                    a.attemptType.name,
                    csvEscape(a.detailSummary),
                    a.source.name
                ).joinToString(",")
            )
        }
        sb.toString()
    }

    suspend fun getAllClientsSnapshot(): List<ConnectedClient> = withContext(Dispatchers.IO) {
        db.clientDao().observeAll().first().map { it.toModel() }
    }

    suspend fun getAllWrongPasswordsSnapshot(): List<WrongPasswordRecord> = withContext(Dispatchers.IO) {
        db.wrongPasswordDao().observeRecent(1000).first().map { it.toModel() }
    }

    suspend fun getAllAttemptsSnapshot(): List<ConnectionAttempt> = withContext(Dispatchers.IO) {
        db.connectionAttemptDao().observeRecent(1000).first().map { it.toModel() }
    }

    private fun csvEscape(v: String): String = "\"" + v.replace("\"", "\"\"") + "\""

    private fun HotspotProfileEntity.toModel(): HotspotProfile = HotspotProfile(
        id = id,
        name = name,
        isActive = isActive,
        updatedAtMs = updatedAtMs,
        config = HotspotConfig(
            profileId = id,
            profileName = name,
            ssid = ssid,
            password = password,
            securityMode = SecurityMode.fromName(securityMode),
            hiddenSsid = hiddenSsid,
            band = WifiBand.fromName(band),
            channel = channel,
            countryCode = countryCode,
            wifiStandard = WifiStandard.fromName(wifiStandard),
            channelWidthMhz = channelWidthMhz,
            beaconInterval = beaconInterval,
            maxClients = maxClients,
            clientIsolation = clientIsolation,
            gatewayIp = gatewayIp,
            subnetPrefix = subnetPrefix,
            dhcpStartIp = dhcpStartIp,
            dhcpEndIp = dhcpEndIp,
            dhcpLeaseTime = dhcpLeaseTime,
            primaryDns = primaryDns,
            secondaryDns = secondaryDns,
            shareUpstreamInternet = shareUpstreamInternet,
            macFilterMode = MacFilterMode.fromName(macFilterMode),
            provisioningMode = com.wifish.app.model.ProvisioningMode.fromName(provisioningMode),
            captureWrongPasswords = captureWrongPasswords,
            captivePortalEnabled = captivePortalEnabled,
            captivePortalPasswordGate = captivePortalPasswordGate,
            captivePortalPort = captivePortalPort,
            captivePortalTitle = captivePortalTitle,
            autoBlockThreshold = autoBlockThreshold,
            autoStopMinutes = autoStopMinutes,
            notifyOnNewClient = notifyOnNewClient,
            notifyOnWrongPassword = notifyOnWrongPassword,
            logProbeRequests = logProbeRequests
        )
    )

    private fun HotspotConfig.toEntity(isActive: Boolean): HotspotProfileEntity = HotspotProfileEntity(
        id = if (profileId > 0L) profileId else 0L,
        name = profileName.ifBlank { ssid },
        ssid = ssid,
        password = password,
        securityMode = securityMode.name,
        hiddenSsid = hiddenSsid,
        band = band.name,
        channel = channel,
        countryCode = countryCode.uppercase(),
        wifiStandard = wifiStandard.name,
        channelWidthMhz = channelWidthMhz,
        beaconInterval = beaconInterval,
        maxClients = maxClients,
        clientIsolation = clientIsolation,
        gatewayIp = gatewayIp.trim(),
        subnetPrefix = subnetPrefix,
        dhcpStartIp = dhcpStartIp.trim(),
        dhcpEndIp = dhcpEndIp.trim(),
        dhcpLeaseTime = dhcpLeaseTime.trim(),
        primaryDns = primaryDns.trim(),
        secondaryDns = secondaryDns.trim(),
        shareUpstreamInternet = shareUpstreamInternet,
        macFilterMode = macFilterMode.name,
        provisioningMode = provisioningMode.name,
        captureWrongPasswords = captureWrongPasswords,
        captivePortalEnabled = captivePortalEnabled,
        captivePortalPasswordGate = captivePortalPasswordGate,
        captivePortalPort = captivePortalPort,
        captivePortalTitle = captivePortalTitle,
        autoBlockThreshold = autoBlockThreshold,
        autoStopMinutes = autoStopMinutes,
        notifyOnNewClient = notifyOnNewClient,
        notifyOnWrongPassword = notifyOnWrongPassword,
        logProbeRequests = logProbeRequests,
        isActive = isActive,
        updatedAtMs = System.currentTimeMillis()
    )

    private fun ClientEntity.toModel(): ConnectedClient = ConnectedClient(
        id = id,
        macAddress = macAddress,
        ipAddress = ipAddress,
        hostname = hostname,
        vendor = vendor,
        deviceType = deviceType,
        osInfo = osInfo,
        userAgent = userAgent,
        isRandomizedMac = isRandomizedMac,
        rssiDbm = rssiDbm,
        frequencyMhz = frequencyMhz,
        channel = channel,
        rxBytes = rxBytes,
        txBytes = txBytes,
        authStatus = ClientAuthStatus.fromName(authStatus),
        isOnline = isOnline,
        portalAuthorized = portalAuthorized,
        isManuallyBlocked = isManuallyBlocked,
        customLabel = customLabel,
        firstSeenMs = firstSeenMs,
        lastSeenMs = lastSeenMs,
        totalConnections = totalConnections,
        failedAuthCount = failedAuthCount,
        wrongPasswordCount = wrongPasswordCount,
        notes = notes
    )

    private fun ConnectionAttemptEntity.toModel(): ConnectionAttempt = ConnectionAttempt(
        id = id,
        timestampMs = timestampMs,
        ssid = ssid,
        macAddress = macAddress,
        ipAddress = ipAddress,
        hostname = hostname,
        vendor = vendor,
        isRandomizedMac = isRandomizedMac,
        deviceInfo = deviceInfo,
        attemptType = AttemptType.fromName(attemptType),
        reasonCode = reasonCode,
        reasonDescription = reasonDescription,
        detailSummary = detailSummary,
        rawLogLine = rawLogLine,
        rssiDbm = rssiDbm,
        source = EventSource.fromName(source)
    )

    private fun ConnectionAttempt.toEntity(): ConnectionAttemptEntity = ConnectionAttemptEntity(
        id = id,
        timestampMs = timestampMs,
        ssid = ssid,
        macAddress = macAddress,
        ipAddress = ipAddress,
        hostname = hostname,
        vendor = vendor,
        isRandomizedMac = isRandomizedMac,
        deviceInfo = deviceInfo,
        attemptType = attemptType.name,
        reasonCode = reasonCode,
        reasonDescription = reasonDescription,
        detailSummary = detailSummary,
        rawLogLine = rawLogLine,
        rssiDbm = rssiDbm,
        source = source.name
    )

    private fun WrongPasswordEntity.toModel(): WrongPasswordRecord = WrongPasswordRecord(
        id = id,
        timestampMs = timestampMs,
        ssid = ssid,
        enteredPassword = enteredPassword,
        isPlaintextCaptured = isPlaintextCaptured,
        macAddress = macAddress,
        ipAddress = ipAddress,
        hostname = hostname,
        vendor = vendor,
        isRandomizedMac = isRandomizedMac,
        deviceInfo = deviceInfo,
        userAgent = userAgent,
        source = EventSource.fromName(source),
        failureReason = failureReason,
        attemptNumber = attemptNumber,
        wasAutoBlocked = wasAutoBlocked,
        rawEvidence = rawEvidence
    )

    private fun WrongPasswordRecord.toEntity(): WrongPasswordEntity = WrongPasswordEntity(
        id = id,
        timestampMs = timestampMs,
        ssid = ssid,
        enteredPassword = enteredPassword,
        isPlaintextCaptured = isPlaintextCaptured,
        macAddress = macAddress,
        ipAddress = ipAddress,
        hostname = hostname,
        vendor = vendor,
        isRandomizedMac = isRandomizedMac,
        deviceInfo = deviceInfo,
        userAgent = userAgent,
        source = source.name,
        failureReason = failureReason,
        attemptNumber = attemptNumber,
        wasAutoBlocked = wasAutoBlocked,
        rawEvidence = rawEvidence
    )

    private fun MacFilterRuleEntity.toModel(): MacFilterRule = MacFilterRule(
        id = id,
        macAddress = macAddress,
        ruleType = MacFilterMode.fromName(ruleType),
        label = label,
        reason = reason,
        createdAtMs = createdAtMs
    )

    private fun HotspotEventEntity.toModel(): HotspotEvent = HotspotEvent(
        id = id,
        timestampMs = timestampMs,
        severity = EventSeverity.fromName(severity),
        tag = tag,
        message = message
    )
}
