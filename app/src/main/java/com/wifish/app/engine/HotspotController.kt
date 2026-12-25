package com.wifish.app.engine

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.wifish.app.data.HotspotRepository
import com.wifish.app.model.AttemptType
import com.wifish.app.model.ClientAuthStatus
import com.wifish.app.model.ConnectionAttempt
import com.wifish.app.model.DeviceCapabilities
import com.wifish.app.model.EventSeverity
import com.wifish.app.model.EventSource
import com.wifish.app.model.HotspotConfig
import com.wifish.app.model.HotspotRunState
import com.wifish.app.model.HotspotRuntimeBackend
import com.wifish.app.model.LiveHotspotState
import com.wifish.app.model.MacFilterMode
import com.wifish.app.model.ProvisioningMode
import com.wifish.app.model.WrongPasswordRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

sealed class HotspotAlert {
    data class WrongPassword(val record: WrongPasswordRecord) : HotspotAlert()
    data class NewClient(val mac: String, val ip: String, val hostname: String, val vendor: String) : HotspotAlert()
    data class AutoBlocked(val mac: String, val ip: String, val attempts: Int) : HotspotAlert()
}

class HotspotController(
    private val appContext: Context,
    val repository: HotspotRepository
) {
    companion object {
        private const val TAG = "HotspotController"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wifiManager: WifiManager by lazy {
        appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    }

    private val discoveryMonitor = NetworkDiscoveryMonitor(appContext)

    private val _liveState = MutableStateFlow(LiveHotspotState())
    val liveState: StateFlow<LiveHotspotState> = _liveState.asStateFlow()

    private val _alerts = MutableSharedFlow<HotspotAlert>(extraBufferCapacity = 32)
    val alerts: SharedFlow<HotspotAlert> = _alerts.asSharedFlow()

    private var activeConfig: HotspotConfig = HotspotConfig()
    private var localOnlyReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var captivePortalServer: CaptivePortalServer? = null
    private var monitorJob: Job? = null
    private var autoShutdownJob: Job? = null

    private val knownSeenIps = ConcurrentHashMap.newKeySet<String>()
    private val seenLogLines = ConcurrentHashMap.newKeySet<String>()

    suspend fun probeDeviceCapabilities(): DeviceCapabilities = withContext(Dispatchers.IO) {
        val rootEnv = RootShellExecutor.probeRootEnvironment()
        val wifi5 = try { wifiManager.is5GHzBandSupported } catch (_: Exception) { false }
        val wifi6 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try { wifiManager.is6GHzBandSupported } catch (_: Exception) { false }
        } else false
        val wpa3 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try { wifiManager.isWpa3SaeSupported } catch (_: Exception) { false }
        } else false

        val binaries = buildList {
            if (rootEnv.hostapdPath != null) add("hostapd (${rootEnv.hostapdPath})")
            if (rootEnv.dnsmasqPath != null) add("dnsmasq (${rootEnv.dnsmasqPath})")
            if (rootEnv.iwPath != null) add("iw (${rootEnv.iwPath})")
            if (rootEnv.iptablesPath != null) add("iptables (${rootEnv.iptablesPath})")
        }

        DeviceCapabilities(
            androidSdkInt = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})",
            isRootAvailable = rootEnv.isRootAvailable,
            rootBinariesFound = binaries,
            wifi24Supported = true,
            wifi5Supported = wifi5,
            wifi6Supported = wifi6,
            wpa3SaeSupported = wpa3,
            localOnlyHotspotSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
            detectedInterfaces = RootShellExecutor.listLocalNetworkInterfaces()
        )
    }

    suspend fun startHotspot(config: HotspotConfig): Result<Unit> = withContext(Dispatchers.IO) {
        val validationErrors = config.validate()
        if (validationErrors.isNotEmpty()) {
            val msg = validationErrors.first()
            _liveState.update { it.copy(runState = HotspotRunState.ERROR, lastError = msg, statusMessage = msg) }
            return@withContext Result.failure(IllegalArgumentException(msg))
        }

        if (_liveState.value.runState == HotspotRunState.RUNNING || _liveState.value.runState == HotspotRunState.STARTING) {
            stopHotspot()
        }

        activeConfig = config
        knownSeenIps.clear()
        seenLogLines.clear()
        discoveryMonitor.resetLogOffsets()

        _liveState.update {
            it.copy(
                runState = HotspotRunState.STARTING,
                lastError = null,
                statusMessage = "Starting Wi-Fi hotspot '${config.ssid}'..."
            )
        }
        repository.logEvent(EventSeverity.INFO, "Hotspot", "Starting hotspot '${config.ssid}' (${config.securityMode.label}, ${config.band.label})")

        val rootEnv = RootShellExecutor.probeRootEnvironment()
        val targetBackend = when (config.provisioningMode) {
            ProvisioningMode.AUTO -> {
                if (rootEnv.isRootAvailable && rootEnv.hostapdPath != null) {
                    HotspotRuntimeBackend.ROOT_HOSTAPD
                } else {
                    HotspotRuntimeBackend.ANDROID_LOCAL_ONLY
                }
            }
            ProvisioningMode.ROOT_HOSTAPD -> {
                if (!rootEnv.isRootAvailable) {
                    val err = "Root access (su) is required for Root hostapd mode. Switch Provisioning Mode to Auto or Standard Android."
                    _liveState.update { it.copy(runState = HotspotRunState.ERROR, lastError = err, statusMessage = err) }
                    repository.logEvent(EventSeverity.ALERT, "Hotspot", err)
                    return@withContext Result.failure(IllegalStateException(err))
                }
                HotspotRuntimeBackend.ROOT_HOSTAPD
            }
            ProvisioningMode.STANDARD_ANDROID -> HotspotRuntimeBackend.ANDROID_LOCAL_ONLY
            ProvisioningMode.SYSTEM_HOTSPOT_MONITOR -> HotspotRuntimeBackend.SYSTEM_HOTSPOT_MONITOR
        }

        val startResult = when (targetBackend) {
            HotspotRuntimeBackend.ROOT_HOSTAPD -> startRootHostapdBackend(config, rootEnv)
            HotspotRuntimeBackend.ANDROID_LOCAL_ONLY -> startAndroidLocalOnlyBackend(config)
            HotspotRuntimeBackend.SYSTEM_HOTSPOT_MONITOR -> startSystemHotspotMonitorBackend(config)
            HotspotRuntimeBackend.NONE -> Result.failure(IllegalStateException("No backend selected"))
        }

        if (startResult.isFailure) {
            val err = startResult.exceptionOrNull()?.message ?: "Failed to start hotspot"
            _liveState.update { it.copy(runState = HotspotRunState.ERROR, lastError = err, statusMessage = err) }
            repository.logEvent(EventSeverity.ALERT, "Hotspot", "Start failed: $err")
            return@withContext Result.failure(startResult.exceptionOrNull() ?: RuntimeException(err))
        }

        val backendDetails = startResult.getOrThrow()

        // Start Captive Portal server if enabled
        var portalUrl = ""
        if (config.captivePortalEnabled) {
            try {
                val dnsPort = if (targetBackend == HotspotRuntimeBackend.ROOT_HOSTAPD) 5353 else null
                val server = CaptivePortalServer(
                    configProvider = { activeConfig },
                    arpMacLookup = { ip -> discoveryMonitor.lookupMacForIp(ip) },
                    hostnameLookup = { ip -> discoveryMonitor.lookupHostnameForIp(ip) },
                    isClientBlocked = { mac, ip -> isClientCurrentlyBlocked(mac, ip) },
                    onClientVisited = { info -> scope.launch { handlePortalClientVisited(info) } },
                    onWrongPasswordCaptured = { info, entered, attemptNum, autoBlock ->
                        scope.launch { handlePortalWrongPassword(info, entered, attemptNum, autoBlock) }
                    },
                    onClientAuthorized = { info -> scope.launch { handlePortalClientAuthorized(info) } },
                    onServerEvent = { msg -> scope.launch { repository.logEvent(EventSeverity.INFO, "CaptivePortal", msg) } }
                )
                val bindHost = if (targetBackend == HotspotRuntimeBackend.ROOT_HOSTAPD) {
                    config.gatewayIp
                } else {
                    "0.0.0.0"
                }
                val actualPort = server.start(bindHost, config.captivePortalPort, dnsPort)
                captivePortalServer = server
                val displayHost = backendDetails.gatewayIp.ifBlank { detectBestLocalIp() }
                portalUrl = "http://$displayHost:$actualPort/"
            } catch (e: Exception) {
                Log.e(TAG, "Captive Portal failed to start", e)
                repository.logEvent(EventSeverity.WARNING, "CaptivePortal", "Captive Portal start error: ${e.message}")
            }
        }

        val effectiveGateway = backendDetails.gatewayIp.ifBlank { detectBestLocalIp() }
        val finalPortalUrl = if (portalUrl.isNotBlank()) {
            portalUrl.replace("http://:", "http://$effectiveGateway:")
        } else ""

        _liveState.update {
            it.copy(
                runState = HotspotRunState.RUNNING,
                backend = targetBackend,
                activeSsid = backendDetails.ssid,
                activePassword = backendDetails.passphrase,
                activeSecurityLabel = backendDetails.securityLabel,
                apInterface = backendDetails.apInterface,
                gatewayIp = effectiveGateway,
                captivePortalUrl = finalPortalUrl,
                startedAtMs = System.currentTimeMillis(),
                lastError = null,
                statusMessage = buildRunningStatusMessage(targetBackend, backendDetails.customConfigApplied, finalPortalUrl)
            )
        }

        repository.logEvent(
            EventSeverity.INFO,
            "Hotspot",
            "Hotspot active via ${targetBackend.label} · SSID: ${backendDetails.ssid} · AP IP: $effectiveGateway"
        )

        startMonitoringLoop(targetBackend == HotspotRuntimeBackend.ROOT_HOSTAPD, backendDetails.apInterface, effectiveGateway)
        startAutoShutdownTimerIfConfigured(config.autoStopMinutes)
        refreshMetricsCounts()

        Result.success(Unit)
    }

    suspend fun stopHotspot() = withContext(Dispatchers.IO) {
        val prevBackend = _liveState.value.backend
        val prevIface = _liveState.value.apInterface

        monitorJob?.cancel()
        monitorJob = null
        autoShutdownJob?.cancel()
        autoShutdownJob = null

        try { captivePortalServer?.stop() } catch (_: Exception) {}
        captivePortalServer = null

        try { localOnlyReservation?.close() } catch (_: Exception) {}
        localOnlyReservation = null

        discoveryMonitor.releaseMulticast()
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) {}
        multicastLock = null

        if (prevBackend == HotspotRuntimeBackend.ROOT_HOSTAPD) {
            val iface = prevIface.ifBlank { "wlan0" }
            RootShellExecutor.executeRootScript(HostapdConfigGenerator.generateNetworkTeardownCommands(iface))
        }

        repository.markAllClientsOffline()
        repository.logEvent(EventSeverity.INFO, "Hotspot", "Hotspot stopped (${prevBackend.label})")

        _liveState.update {
            it.copy(
                runState = HotspotRunState.STOPPED,
                backend = HotspotRuntimeBackend.NONE,
                apInterface = "",
                captivePortalUrl = "",
                startedAtMs = 0L,
                lastError = null,
                statusMessage = "Hotspot stopped."
            )
        }
        refreshMetricsCounts()
    }

    suspend fun restartHotspot(config: HotspotConfig): Result<Unit> {
        stopHotspot()
        delay(400)
        return startHotspot(config)
    }

    suspend fun refreshMetricsCounts() {
        val clients = repository.getAllClientsSnapshot()
        val wrong = repository.getAllWrongPasswordsSnapshot()
        val attempts = repository.getAllAttemptsSnapshot()
        val online = clients.count { it.isOnline && it.authStatus != ClientAuthStatus.BLOCKED }
        val blocked = clients.count { it.isManuallyBlocked || it.authStatus == ClientAuthStatus.BLOCKED }
        val portalHits = _liveState.value.portalRequestsHandled

        _liveState.update {
            it.copy(
                connectedCount = online,
                attemptsCount = attempts.size,
                wrongPasswordCount = wrong.size,
                blockedCount = blocked,
                portalRequestsHandled = portalHits
            )
        }
    }

    suspend fun disconnectClientRoot(macAddress: String): Boolean = withContext(Dispatchers.IO) {
        val iface = _liveState.value.apInterface.ifBlank { "wlan0" }
        val res = RootShellExecutor.executeRoot(
            "hostapd_cli -p ${HostapdConfigGenerator.CTRL_DIR} -i $iface deauthenticate ${IpNetworkUtils.normalizeMac(macAddress)}",
            4L
        )
        if (res.isSuccess) {
            repository.updateClientStatusOnline(macAddress, false)
            repository.logEvent(EventSeverity.WARNING, "AccessControl", "Deauthenticated client $macAddress via hostapd_cli")
            true
        } else false
    }

    suspend fun testLiveCaptivePortalWrongPassword(enteredPassword: String): Result<Int> = withContext(Dispatchers.IO) {
        val server = captivePortalServer
        if (server != null && server.isRunning) {
            val res = server.sendLocalTestAuthAttempt(enteredPassword)
            delay(150)
            refreshMetricsCounts()
            res
        } else {
            Result.failure(IllegalStateException("Start the hotspot with Captive Portal enabled to run live HTTP test."))
        }
    }

    suspend fun runSimulatedIntruderScenario(useLivePortalIfRunning: Boolean): String = withContext(Dispatchers.IO) {
        val cfg = activeConfig
        val gwIp = _liveState.value.gatewayIp.ifBlank { cfg.gatewayIp }
        if (useLivePortalIfRunning && captivePortalServer?.isRunning == true) {
            val wrongGuess = listOf("12345678", "password1", "qwerty2026", "admin123").random()
            captivePortalServer?.sendLocalTestAuthAttempt(
                wrongGuess,
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"
            )
            delay(200)
            refreshMetricsCounts()
            return@withContext "Sent live wrong password '$wrongGuess' to local Captive Portal server."
        }

        val scenario = DemoSimulationEngine.pickRandomScenario(gwIp)
        val fp = DeviceFingerprintAnalyzer.analyze(scenario.intruderMac, scenario.hostname, scenario.userAgent, -59)

        repository.upsertClientSeen(
            macAddress = scenario.intruderMac,
            ipAddress = scenario.intruderIp,
            hostname = scenario.hostname,
            userAgent = scenario.userAgent,
            rssiDbm = -59,
            authStatus = ClientAuthStatus.PORTAL_PENDING,
            incrementFailedAuth = true,
            incrementWrongPassword = true
        )

        val existingWrongCount = repository.countWrongPasswordsFor(scenario.intruderMac, scenario.intruderIp) + 1
        val shouldAutoBlock = cfg.autoBlockThreshold > 0 && existingWrongCount >= cfg.autoBlockThreshold

        val wrongRecord = DemoSimulationEngine.createWrongPasswordRecord(cfg, scenario, existingWrongCount, shouldAutoBlock)
        repository.recordWrongPassword(wrongRecord)

        repository.recordConnectionAttempt(
            ConnectionAttempt(
                ssid = cfg.ssid,
                macAddress = scenario.intruderMac,
                ipAddress = scenario.intruderIp,
                hostname = scenario.hostname,
                vendor = fp.vendor,
                isRandomizedMac = fp.isRandomizedMac,
                deviceInfo = "${fp.deviceType} · ${fp.osInfo}",
                attemptType = AttemptType.AUTH_FAILED_WRONG_PASSWORD,
                reasonCode = 15,
                reasonDescription = "Incorrect Wi-Fi password entered ($existingWrongCount attempt(s))",
                detailSummary = "Simulated client entered wrong password '${scenario.wrongPasswordEntered}'",
                rawLogLine = scenario.hostapdLogLine,
                rssiDbm = -59,
                source = EventSource.SIMULATOR
            )
        )

        if (shouldAutoBlock) {
            repository.setClientBlocked(scenario.intruderMac, true, "Auto-blocked after $existingWrongCount wrong password attempts")
            _alerts.tryEmit(HotspotAlert.AutoBlocked(scenario.intruderMac, scenario.intruderIp, existingWrongCount))
        }
        _alerts.tryEmit(HotspotAlert.WrongPassword(wrongRecord))
        repository.logEvent(
            EventSeverity.ALERT,
            "Simulator",
            "Captured wrong password '${scenario.wrongPasswordEntered}' from ${scenario.intruderMac} (${fp.vendor})"
        )
        refreshMetricsCounts()
        "Simulated wrong password '${scenario.wrongPasswordEntered}' from ${scenario.intruderMac} (${fp.vendor})"
    }

    suspend fun runSimulatedConnectedClient(): String = withContext(Dispatchers.IO) {
        val cfg = activeConfig
        val gwIp = _liveState.value.gatewayIp.ifBlank { cfg.gatewayIp }
        val (ip, attempt, status) = DemoSimulationEngine.createNormalClientAttempt(cfg, gwIp)
        repository.upsertClientSeen(
            macAddress = attempt.macAddress,
            ipAddress = ip,
            hostname = attempt.hostname,
            rssiDbm = attempt.rssiDbm,
            authStatus = status,
            portalAuthorized = true,
            incrementConnection = true
        )
        repository.recordConnectionAttempt(attempt)
        repository.logEvent(EventSeverity.INFO, "Simulator", "Authorized client ${attempt.macAddress} ($ip) joined hotspot")
        _alerts.tryEmit(HotspotAlert.NewClient(attempt.macAddress, ip, attempt.hostname, attempt.vendor))
        refreshMetricsCounts()
        "Simulated connected client ${attempt.macAddress} ($ip · ${attempt.vendor})"
    }

    private data class BackendStartResult(
        val ssid: String,
        val passphrase: String,
        val securityLabel: String,
        val apInterface: String,
        val gatewayIp: String,
        val customConfigApplied: Boolean
    )

    private suspend fun startRootHostapdBackend(
        config: HotspotConfig,
        rootEnv: RootEnvironmentInfo
    ): Result<BackendStartResult> = withContext(Dispatchers.IO) {
        val apIface = rootEnv.wirelessInterfaces.firstOrNull { it.contains("wlan1") || it.contains("ap") }
            ?: rootEnv.wirelessInterfaces.firstOrNull()
            ?: "wlan0"
        val upstreamIface = rootEnv.upstreamInterface
        val hostapdBin = rootEnv.hostapdPath ?: "hostapd"
        val dnsmasqBin = rootEnv.dnsmasqPath

        val hostapdConf = HostapdConfigGenerator.generateHostapdConf(config, apIface)
        val dnsmasqConf = HostapdConfigGenerator.generateDnsmasqConf(config, apIface)
        val macRules = repository.getMacRulesByType(MacFilterMode.ALLOWLIST) + repository.getMacRulesByType(MacFilterMode.BLOCKLIST)
        val acceptList = HostapdConfigGenerator.generateMacListFile(macRules, MacFilterMode.ALLOWLIST)
        val denyList = HostapdConfigGenerator.generateMacListFile(macRules, MacFilterMode.BLOCKLIST)

        val setupCmds = HostapdConfigGenerator.generateNetworkSetupCommands(
            config = config,
            apInterface = apIface,
            upstreamInterface = upstreamIface,
            httpPortalPort = config.captivePortalPort,
            dnsRedirectPort = 5353
        )
        val launchCmds = mutableListOf<String>()
        launchCmds += "mkdir -p ${HostapdConfigGenerator.WORK_DIR}"
        launchCmds += "cat << 'EOF_HOSTAPD' > ${HostapdConfigGenerator.WORK_DIR}/hostapd.conf\n$hostapdConf\nEOF_HOSTAPD"
        launchCmds += "cat << 'EOF_DNSMASQ' > ${HostapdConfigGenerator.WORK_DIR}/dnsmasq.conf\n$dnsmasqConf\nEOF_DNSMASQ"
        launchCmds += "cat << 'EOF_ACCEPT' > ${HostapdConfigGenerator.WORK_DIR}/accept_mac.list\n$acceptList\nEOF_ACCEPT"
        launchCmds += "cat << 'EOF_DENY' > ${HostapdConfigGenerator.WORK_DIR}/deny_mac.list\n$denyList\nEOF_DENY"
        launchCmds += "chmod 644 ${HostapdConfigGenerator.WORK_DIR}/*.conf ${HostapdConfigGenerator.WORK_DIR}/*.list"
        launchCmds += setupCmds
        launchCmds += "$hostapdBin -dd -t ${HostapdConfigGenerator.WORK_DIR}/hostapd.conf > ${HostapdConfigGenerator.WORK_DIR}/hostapd.log 2>&1 &"
        if (dnsmasqBin != null) {
            launchCmds += "$dnsmasqBin -C ${HostapdConfigGenerator.WORK_DIR}/dnsmasq.conf -d > ${HostapdConfigGenerator.WORK_DIR}/dnsmasq.log 2>&1 &"
        }

        val execRes = RootShellExecutor.executeRootScript(launchCmds, 15L)
        if (!execRes.isSuccess) {
            return@withContext Result.failure(RuntimeException("Root hostapd launch error: ${execRes.stderr.ifBlank { execRes.stdout }}"))
        }
        delay(700)
        val aliveCheck = RootShellExecutor.executeRoot("pgrep -f hostapd.conf >/dev/null && echo RUNNING || echo FAILED", 4L)
        if (aliveCheck.stdout.contains("FAILED")) {
            val logSnippet = RootShellExecutor.executeRoot("tail -n 8 ${HostapdConfigGenerator.WORK_DIR}/hostapd.log 2>/dev/null", 3L).stdout
            return@withContext Result.failure(RuntimeException("hostapd did not stay running. Log: ${logSnippet.ifBlank { "check driver/interface permissions" }}"))
        }

        val gwIp = detectInterfaceIpv4(apIface) ?: config.gatewayIp
        Result.success(
            BackendStartResult(
                ssid = config.ssid,
                passphrase = config.password,
                securityLabel = config.securityMode.label,
                apInterface = apIface,
                gatewayIp = gwIp,
                customConfigApplied = true
            )
        )
    }

    private suspend fun startAndroidLocalOnlyBackend(config: HotspotConfig): Result<BackendStartResult> =
        suspendCancellableCoroutine { cont ->
            try {
                multicastLock = wifiManager.createMulticastLock("WiFishHotspotMcast")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
                val mainExecutor = java.util.concurrent.Executor { runnable ->
                    Handler(Looper.getMainLooper()).post(runnable)
                }

                val callback = object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                        localOnlyReservation = reservation
                        val info = HiddenSoftApBridge.readReservationInfo(reservation, config, customApplied = false)
                        val (apIface, gwIp) = detectHotspotInterfaceAndIp()
                        if (cont.isActive) {
                            cont.resume(
                                Result.success(
                                    BackendStartResult(
                                        ssid = info.ssid,
                                        passphrase = info.passphrase,
                                        securityLabel = info.securityLabel,
                                        apInterface = apIface,
                                        gatewayIp = gwIp,
                                        customConfigApplied = info.isCustomConfigApplied
                                    )
                                )
                            )
                        }
                    }

                    override fun onStopped() {
                        scope.launch {
                            if (_liveState.value.runState == HotspotRunState.RUNNING) {
                                stopHotspot()
                                repository.logEvent(EventSeverity.WARNING, "Hotspot", "LocalOnlyHotspot was stopped by the system")
                            }
                        }
                    }

                    override fun onFailed(reason: Int) {
                        val msg = when (reason) {
                            ERROR_NO_CHANNEL -> "No Wi-Fi channel available (try changing Band or turning off system hotspot)."
                            ERROR_INCOMPATIBLE_MODE -> "Incompatible mode: turn off system Wi-Fi tethering/hotspot first, then retry."
                            ERROR_TETHERING_DISALLOWED -> "Tethering / LocalOnlyHotspot is disallowed by device policy."
                            else -> "Android LocalOnlyHotspot failed to start (code $reason). Ensure Nearby Wi-Fi / Location permissions are granted and system hotspot is off."
                        }
                        if (cont.isActive) {
                            cont.resume(Result.failure(RuntimeException(msg)))
                        }
                    }
                }

                val customStarted = HiddenSoftApBridge.tryStartCustomLocalOnlyHotspot(
                    wifiManager = wifiManager,
                    config = config,
                    executor = mainExecutor,
                    callback = object : WifiManager.LocalOnlyHotspotCallback() {
                        override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                            localOnlyReservation = reservation
                            val info = HiddenSoftApBridge.readReservationInfo(reservation, config, customApplied = true)
                            val (apIface, gwIp) = detectHotspotInterfaceAndIp()
                            if (cont.isActive) {
                                cont.resume(
                                    Result.success(
                                        BackendStartResult(
                                            ssid = info.ssid,
                                            passphrase = info.passphrase,
                                            securityLabel = info.securityLabel,
                                            apInterface = apIface,
                                            gatewayIp = gwIp,
                                            customConfigApplied = true
                                        )
                                    )
                                )
                            }
                        }
                        override fun onStopped() {
                            scope.launch {
                                if (_liveState.value.runState == HotspotRunState.RUNNING) stopHotspot()
                            }
                        }
                        override fun onFailed(reason: Int) {
                            // Fall back to standard LocalOnlyHotspot if custom config failed
                            try {
                                HiddenSoftApBridge.startStandardLocalOnlyHotspot(wifiManager, callback)
                            } catch (e: Exception) {
                                if (cont.isActive) cont.resume(Result.failure(e))
                            }
                        }
                    }
                )

                if (!customStarted) {
                    HiddenSoftApBridge.startStandardLocalOnlyHotspot(wifiManager, callback)
                }
            } catch (se: SecurityException) {
                if (cont.isActive) {
                    cont.resume(Result.failure(SecurityException("Missing Wi-Fi permission (NEARBY_WIFI_DEVICES / ACCESS_FINE_LOCATION). Grant permissions and retry.")))
                }
            } catch (e: Exception) {
                if (cont.isActive) {
                    cont.resume(Result.failure(e))
                }
            }
        }

    private fun startSystemHotspotMonitorBackend(config: HotspotConfig): Result<BackendStartResult> {
        discoveryMonitor.acquireMulticast()
        val (apIface, detectedIp) = detectHotspotInterfaceAndIp()
        val gwIp = detectedIp.ifBlank { config.gatewayIp }
        return Result.success(
            BackendStartResult(
                ssid = config.ssid,
                passphrase = config.password,
                securityLabel = config.securityMode.label,
                apInterface = apIface.ifBlank { "ap0" },
                gatewayIp = gwIp,
                customConfigApplied = true
            )
        )
    }

    private fun startMonitoringLoop(isRootBackend: Boolean, apInterface: String, gatewayIp: String) {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            discoveryMonitor.acquireMulticast()
            var cycle = 0
            while (isActive) {
                try {
                    // 1. Poll ARP / dnsmasq / hostapd STAs
                    val clients = discoveryMonitor.pollSubnetClients(
                        apInterface = apInterface,
                        gatewayIp = gatewayIp,
                        isRootBackend = isRootBackend
                    )
                    clients.forEach { discovered ->
                        handleDiscoveredSubnetClient(discovered)
                    }

                    // 2. Poll hostapd / dnsmasq logs (root backend)
                    if (isRootBackend) {
                        val rootLogs = discoveryMonitor.pollRootLogLines()
                        rootLogs.forEach { (line, source) ->
                            val dedupeKey = "${source.name}:$line"
                            if (seenLogLines.add(dedupeKey)) {
                                HostapdLogParser.parseLogLine(line, source)?.let { parsed ->
                                    handleParsedWifiEvent(parsed)
                                }
                            }
                        }
                    }

                    // 3. Periodically inspect system logcat for hostapd / SoftApManager auth failures
                    if (cycle % 3 == 0) {
                        val logLines = discoveryMonitor.pollSystemLogcatLines()
                        logLines.forEach { line ->
                            val dedupeKey = "LOGCAT:$line"
                            if (seenLogLines.add(dedupeKey)) {
                                HostapdLogParser.parseLogLine(line, EventSource.LOGCAT)?.let { parsed ->
                                    handleParsedWifiEvent(parsed)
                                }
                            }
                        }
                        if (seenLogLines.size > 1000) seenLogLines.clear()
                    }

                    // 4. Refresh counters & portal counter
                    refreshMetricsCounts()
                    if (cycle == 1 && _liveState.value.gatewayIp.isBlank()) {
                        val detected = detectBestLocalIp()
                        if (detected.isNotBlank()) {
                            _liveState.update { it.copy(gatewayIp = detected) }
                        }
                    }
                    cycle++
                } catch (e: Exception) {
                    Log.w(TAG, "Monitor cycle error: ${e.message}")
                }
                delay(2500L)
            }
        }
    }

    private suspend fun handleDiscoveredSubnetClient(discovered: DiscoveredSubnetClient) {
        val cfg = activeConfig
        val clientKey = discovered.macAddress.ifBlank { discovered.ipAddress }
        val isNewInSession = knownSeenIps.add(clientKey)
        val isBlocked = isClientCurrentlyBlocked(discovered.macAddress, discovered.ipAddress)

        if (isBlocked) {
            repository.recordConnectionAttempt(
                ConnectionAttempt(
                    ssid = cfg.ssid,
                    macAddress = discovered.macAddress,
                    ipAddress = discovered.ipAddress,
                    hostname = discovered.hostname,
                    vendor = OuiDatabase.lookupVendor(discovered.macAddress),
                    isRandomizedMac = IpNetworkUtils.isRandomizedMac(discovered.macAddress),
                    attemptType = AttemptType.BLOCKED_BY_MAC_FILTER,
                    reasonDescription = "Blocked device attempted to communicate on hotspot",
                    detailSummary = "Blocked client detected at ${discovered.ipAddress}",
                    rssiDbm = discovered.rssiDbm,
                    source = discovered.source
                )
            )
            return
        }

        val status = when {
            cfg.captivePortalEnabled && cfg.captivePortalPasswordGate -> ClientAuthStatus.PORTAL_PENDING
            discovered.isAuthorizedOnAp -> ClientAuthStatus.AUTHORIZED
            else -> ClientAuthStatus.CONNECTED
        }

        val entity = repository.upsertClientSeen(
            macAddress = discovered.macAddress,
            ipAddress = discovered.ipAddress,
            hostname = discovered.hostname,
            rssiDbm = discovered.rssiDbm,
            frequencyMhz = discovered.frequencyMhz,
            authStatus = status,
            incrementConnection = isNewInSession
        )

        if (isNewInSession) {
            repository.recordConnectionAttempt(
                ConnectionAttempt(
                    ssid = cfg.ssid,
                    macAddress = entity.macAddress,
                    ipAddress = entity.ipAddress,
                    hostname = entity.hostname,
                    vendor = entity.vendor,
                    isRandomizedMac = entity.isRandomizedMac,
                    deviceInfo = "${entity.deviceType} · ${entity.osInfo}",
                    attemptType = AttemptType.PROBE_SCAN_DETECTED,
                    reasonDescription = "Device discovered on hotspot network",
                    detailSummary = "Discovered ${entity.vendor} (${entity.ipAddress.ifBlank { "no IP yet" }}) via ${discovered.source.label}",
                    rssiDbm = discovered.rssiDbm,
                    source = discovered.source
                )
            )
            if (cfg.notifyOnNewClient) {
                _alerts.tryEmit(
                    HotspotAlert.NewClient(entity.macAddress, entity.ipAddress, entity.hostname, entity.vendor)
                )
            }
        }
    }

    private suspend fun handleParsedWifiEvent(event: ParsedWifiEvent) {
        val cfg = activeConfig
        when (event) {
            is ParsedWifiEvent.WrongPasswordDetected -> {
                val vendor = OuiDatabase.lookupVendor(event.macAddress)
                val isRandom = IpNetworkUtils.isRandomizedMac(event.macAddress)
                val fp = DeviceFingerprintAnalyzer.analyze(event.macAddress, "", "", null)
                val client = repository.upsertClientSeen(
                    macAddress = event.macAddress,
                    authStatus = ClientAuthStatus.PORTAL_PENDING,
                    incrementFailedAuth = true,
                    incrementWrongPassword = true
                )
                val wrongAttemptNum = repository.countWrongPasswordsFor(event.macAddress, "")
                val shouldAutoBlock = cfg.autoBlockThreshold > 0 && wrongAttemptNum >= cfg.autoBlockThreshold

                val wrongRecord = WrongPasswordRecord(
                    ssid = cfg.ssid,
                    enteredPassword = "[Encrypted WPA2/WPA3 Handshake Mismatch — Reason ${event.reasonCode ?: 15}]",
                    isPlaintextCaptured = false,
                    macAddress = event.macAddress,
                    ipAddress = client.ipAddress,
                    hostname = client.hostname,
                    vendor = vendor,
                    isRandomizedMac = isRandom,
                    deviceInfo = "${fp.deviceType} · ${fp.osInfo}",
                    source = event.source,
                    failureReason = event.reasonDescription,
                    attemptNumber = wrongAttemptNum.coerceAtLeast(1),
                    wasAutoBlocked = shouldAutoBlock,
                    rawEvidence = event.rawLine
                )
                repository.recordWrongPassword(wrongRecord)
                repository.recordConnectionAttempt(
                    ConnectionAttempt(
                        ssid = cfg.ssid,
                        macAddress = event.macAddress,
                        ipAddress = client.ipAddress,
                        hostname = client.hostname,
                        vendor = vendor,
                        isRandomizedMac = isRandom,
                        deviceInfo = "${fp.deviceType} · ${fp.osInfo}",
                        attemptType = AttemptType.AUTH_FAILED_WRONG_PASSWORD,
                        reasonCode = event.reasonCode,
                        reasonDescription = event.reasonDescription,
                        detailSummary = event.detailSummary,
                        rawLogLine = event.rawLine,
                        source = event.source
                    )
                )
                repository.logEvent(
                    EventSeverity.ALERT,
                    "WrongPassword",
                    "Wrong Wi-Fi password / PSK mismatch from ${event.macAddress} ($vendor) — ${event.reasonDescription}"
                )
                if (shouldAutoBlock) {
                    repository.setClientBlocked(event.macAddress, true, "Auto-blocked after $wrongAttemptNum handshake failures")
                    _alerts.tryEmit(HotspotAlert.AutoBlocked(event.macAddress, client.ipAddress, wrongAttemptNum))
                }
                if (cfg.notifyOnWrongPassword) {
                    _alerts.tryEmit(HotspotAlert.WrongPassword(wrongRecord))
                }
            }

            is ParsedWifiEvent.ClientConnected -> {
                val entity = repository.upsertClientSeen(
                    macAddress = event.macAddress,
                    rssiDbm = event.rssiDbm,
                    authStatus = ClientAuthStatus.CONNECTED,
                    incrementConnection = true
                )
                repository.recordConnectionAttempt(
                    ConnectionAttempt(
                        ssid = cfg.ssid,
                        macAddress = event.macAddress,
                        ipAddress = entity.ipAddress,
                        hostname = entity.hostname,
                        vendor = entity.vendor,
                        isRandomizedMac = entity.isRandomizedMac,
                        deviceInfo = "${entity.deviceType} · ${entity.osInfo}",
                        attemptType = AttemptType.AUTH_SUCCESS,
                        reasonDescription = "STA connected to AP",
                        detailSummary = event.rawLine.take(160),
                        rawLogLine = event.rawLine,
                        rssiDbm = event.rssiDbm,
                        source = event.source
                    )
                )
                if (cfg.notifyOnNewClient) {
                    _alerts.tryEmit(HotspotAlert.NewClient(entity.macAddress, entity.ipAddress, entity.hostname, entity.vendor))
                }
            }

            is ParsedWifiEvent.ClientDisconnected -> {
                repository.updateClientStatusOnline(event.macAddress, false)
                val vendor = OuiDatabase.lookupVendor(event.macAddress)
                repository.recordConnectionAttempt(
                    ConnectionAttempt(
                        ssid = cfg.ssid,
                        macAddress = event.macAddress,
                        vendor = vendor,
                        isRandomizedMac = IpNetworkUtils.isRandomizedMac(event.macAddress),
                        attemptType = AttemptType.DISCONNECTED,
                        reasonCode = event.reasonCode,
                        reasonDescription = event.reasonDescription,
                        detailSummary = "Client disconnected: ${event.reasonDescription}",
                        rawLogLine = event.rawLine,
                        source = event.source
                    )
                )
            }

            is ParsedWifiEvent.ProbeRequestEvent -> {
                if (cfg.logProbeRequests) {
                    val vendor = OuiDatabase.lookupVendor(event.macAddress)
                    repository.recordConnectionAttempt(
                        ConnectionAttempt(
                            ssid = event.probedSsid ?: cfg.ssid,
                            macAddress = event.macAddress,
                            vendor = vendor,
                            isRandomizedMac = IpNetworkUtils.isRandomizedMac(event.macAddress),
                            attemptType = AttemptType.PROBE_REQUEST,
                            reasonDescription = "802.11 Probe Request observed",
                            detailSummary = if (event.probedSsid != null) "Probed SSID '${event.probedSsid}'" else "Broadcast probe request",
                            rawLogLine = event.rawLine,
                            rssiDbm = event.rssiDbm,
                            source = EventSource.HOSTAPD
                        )
                    )
                }
            }

            is ParsedWifiEvent.AssociationAttempt -> {
                val vendor = OuiDatabase.lookupVendor(event.macAddress)
                repository.recordConnectionAttempt(
                    ConnectionAttempt(
                        ssid = cfg.ssid,
                        macAddress = event.macAddress,
                        vendor = vendor,
                        isRandomizedMac = IpNetworkUtils.isRandomizedMac(event.macAddress),
                        attemptType = event.attemptType,
                        reasonCode = event.reasonCode,
                        reasonDescription = event.reasonDescription,
                        detailSummary = event.detailSummary,
                        rawLogLine = event.rawLine,
                        source = event.source
                    )
                )
            }

            is ParsedWifiEvent.DhcpEvent -> {
                val fp = DeviceFingerprintAnalyzer.analyze(event.macAddress.orEmpty(), event.hostname.orEmpty())
                if (!event.macAddress.isNullOrBlank() || !event.ipAddress.isNullOrBlank()) {
                    repository.upsertClientSeen(
                        macAddress = event.macAddress.orEmpty(),
                        ipAddress = event.ipAddress.orEmpty(),
                        hostname = event.hostname.orEmpty(),
                        authStatus = ClientAuthStatus.CONNECTED
                    )
                }
                repository.recordConnectionAttempt(
                    ConnectionAttempt(
                        ssid = cfg.ssid,
                        macAddress = event.macAddress.orEmpty(),
                        ipAddress = event.ipAddress.orEmpty(),
                        hostname = event.hostname.orEmpty(),
                        vendor = fp.vendor,
                        isRandomizedMac = fp.isRandomizedMac,
                        attemptType = AttemptType.DHCP_REQUEST,
                        reasonDescription = "DHCP lease event",
                        detailSummary = event.summary,
                        rawLogLine = event.rawLine,
                        source = EventSource.DHCP
                    )
                )
            }
        }
    }

    private suspend fun handlePortalClientVisited(info: PortalClientInfo) {
        val cfg = activeConfig
        _liveState.update { it.copy(portalRequestsHandled = it.portalRequestsHandled + 1) }

        val client = repository.upsertClientSeen(
            macAddress = info.macAddress,
            ipAddress = info.ipAddress,
            hostname = info.hostname,
            userAgent = info.userAgent,
            authStatus = if (cfg.captivePortalPasswordGate) ClientAuthStatus.PORTAL_PENDING else ClientAuthStatus.AUTHORIZED,
            portalAuthorized = if (!cfg.captivePortalPasswordGate) true else null,
            incrementConnection = knownSeenIps.add(info.macAddress.ifBlank { info.ipAddress })
        )
        repository.recordConnectionAttempt(
            ConnectionAttempt(
                ssid = cfg.ssid,
                macAddress = client.macAddress,
                ipAddress = client.ipAddress,
                hostname = client.hostname,
                vendor = info.vendor,
                isRandomizedMac = info.isRandomizedMac,
                deviceInfo = "${info.deviceType} · ${info.osInfo}",
                attemptType = AttemptType.PROBE_SCAN_DETECTED,
                reasonDescription = "Client opened Captive Portal",
                detailSummary = "Portal visit from ${info.ipAddress} (${info.osInfo})${if (info.extraClientMeta.isNotBlank()) " [${info.extraClientMeta}]" else ""}",
                rawLogLine = "UA=${info.userAgent}",
                source = EventSource.CAPTIVE_PORTAL
            )
        )
        if (cfg.notifyOnNewClient) {
            _alerts.tryEmit(HotspotAlert.NewClient(client.macAddress, client.ipAddress, client.hostname, info.vendor))
        }
    }

    private suspend fun handlePortalWrongPassword(
        info: PortalClientInfo,
        enteredPassword: String,
        attemptNumber: Int,
        shouldAutoBlock: Boolean
    ) {
        val cfg = activeConfig
        val client = repository.upsertClientSeen(
            macAddress = info.macAddress,
            ipAddress = info.ipAddress,
            hostname = info.hostname,
            userAgent = info.userAgent,
            authStatus = if (shouldAutoBlock) ClientAuthStatus.BLOCKED else ClientAuthStatus.PORTAL_PENDING,
            incrementFailedAuth = true,
            incrementWrongPassword = true
        )
        val offenderKey = info.macAddress.ifBlank { info.ipAddress }
        val totalWrong = repository.countWrongPasswordsFor(info.macAddress, info.ipAddress).coerceAtLeast(attemptNumber)
        val autoBlock = shouldAutoBlock || (cfg.autoBlockThreshold > 0 && totalWrong >= cfg.autoBlockThreshold)

        val record = WrongPasswordRecord(
            ssid = cfg.ssid,
            enteredPassword = enteredPassword,
            isPlaintextCaptured = true,
            macAddress = client.macAddress,
            ipAddress = info.ipAddress,
            hostname = info.hostname,
            vendor = info.vendor,
            isRandomizedMac = info.isRandomizedMac,
            deviceInfo = "${info.deviceType} · ${info.osInfo}",
            userAgent = info.userAgent,
            source = EventSource.CAPTIVE_PORTAL,
            failureReason = "Incorrect Wi-Fi password entered on Captive Portal (attempt #$totalWrong)",
            attemptNumber = totalWrong,
            wasAutoBlocked = autoBlock,
            rawEvidence = "POST /auth from ${info.ipAddress} | UA=${info.userAgent}${if (info.extraClientMeta.isNotBlank()) " | ${info.extraClientMeta}" else ""}"
        )
        repository.recordWrongPassword(record)
        repository.recordConnectionAttempt(
            ConnectionAttempt(
                ssid = cfg.ssid,
                macAddress = client.macAddress,
                ipAddress = info.ipAddress,
                hostname = info.hostname,
                vendor = info.vendor,
                isRandomizedMac = info.isRandomizedMac,
                deviceInfo = "${info.deviceType} · ${info.osInfo}",
                attemptType = AttemptType.AUTH_FAILED_WRONG_PASSWORD,
                reasonCode = 15,
                reasonDescription = "Incorrect password submitted on Captive Portal",
                detailSummary = "Wrong password '$enteredPassword' submitted by ${info.ipAddress} (${info.osInfo})",
                rawLogLine = record.rawEvidence,
                source = EventSource.CAPTIVE_PORTAL
            )
        )
        repository.logEvent(
            EventSeverity.ALERT,
            "WrongPassword",
            "Captured incorrect password '$enteredPassword' from ${info.ipAddress} (${info.vendor} · ${info.osInfo})"
        )

        if (autoBlock) {
            if (IpNetworkUtils.isValidMac(info.macAddress)) {
                repository.setClientBlocked(info.macAddress, true, "Auto-blocked after $totalWrong wrong password attempts")
            }
            if (_liveState.value.backend == HotspotRuntimeBackend.ROOT_HOSTAPD && info.ipAddress.isNotBlank()) {
                RootShellExecutor.executeRoot("iptables -I FORWARD -s ${info.ipAddress} -j DROP 2>/dev/null || true", 3L)
            }
            _alerts.tryEmit(HotspotAlert.AutoBlocked(offenderKey, info.ipAddress, totalWrong))
        }
        if (cfg.notifyOnWrongPassword) {
            _alerts.tryEmit(HotspotAlert.WrongPassword(record))
        }
        refreshMetricsCounts()
    }

    private suspend fun handlePortalClientAuthorized(info: PortalClientInfo) {
        val cfg = activeConfig
        val client = repository.upsertClientSeen(
            macAddress = info.macAddress,
            ipAddress = info.ipAddress,
            hostname = info.hostname,
            userAgent = info.userAgent,
            authStatus = ClientAuthStatus.AUTHORIZED,
            portalAuthorized = true,
            incrementConnection = true
        )
        captivePortalServer?.resetWrongAttemptsForClient(client.macAddress.ifBlank { info.ipAddress })

        if (_liveState.value.backend == HotspotRuntimeBackend.ROOT_HOSTAPD && info.ipAddress.isNotBlank()) {
            RootShellExecutor.executeRoot("iptables -I FORWARD -s ${info.ipAddress} -j ACCEPT 2>/dev/null || true", 3L)
        }

        repository.recordConnectionAttempt(
            ConnectionAttempt(
                ssid = cfg.ssid,
                macAddress = client.macAddress,
                ipAddress = info.ipAddress,
                hostname = info.hostname,
                vendor = info.vendor,
                isRandomizedMac = info.isRandomizedMac,
                deviceInfo = "${info.deviceType} · ${info.osInfo}",
                attemptType = AttemptType.AUTH_SUCCESS,
                reasonCode = 0,
                reasonDescription = "Client authenticated via Captive Portal",
                detailSummary = "Correct password entered by ${info.ipAddress} (${info.osInfo})",
                source = EventSource.CAPTIVE_PORTAL
            )
        )
        repository.logEvent(
            EventSeverity.INFO,
            "CaptivePortal",
            "Client authorized: ${info.ipAddress} (${info.vendor} · ${info.osInfo})"
        )
        refreshMetricsCounts()
    }

    private suspend fun isClientCurrentlyBlocked(mac: String, ip: String): Boolean {
        if (mac.isNotBlank() && repository.isMacBlockedByRule(mac)) return true
        if (mac.isBlank() && ip.isNotBlank()) {
            val clients = repository.getAllClientsSnapshot()
            val match = clients.firstOrNull { it.ipAddress == ip }
            if (match != null && (match.isManuallyBlocked || match.authStatus == ClientAuthStatus.BLOCKED)) {
                return true
            }
        }
        return false
    }

    private fun startAutoShutdownTimerIfConfigured(minutes: Int) {
        autoShutdownJob?.cancel()
        if (minutes <= 0) return
        autoShutdownJob = scope.launch {
            delay(minutes * 60_000L)
            repository.logEvent(EventSeverity.INFO, "AutoStop", "Auto-shutdown timer ($minutes min) expired; stopping hotspot.")
            stopHotspot()
        }
    }

    private fun detectHotspotInterfaceAndIp(): Pair<String, String> {
        val apPrefixes = listOf("ap", "softap", "swlan", "wlan1", "wlan2", "wlan0")
        val candidates = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        for (prefix in apPrefixes) {
            for (iface in candidates) {
                if (!iface.isUp || iface.isLoopback) continue
                if (iface.name.startsWith(prefix)) {
                    val ip = iface.inetAddresses?.toList()
                        ?.filterIsInstance<Inet4Address>()
                        ?.firstOrNull { !it.isLoopbackAddress }
                        ?.hostAddress
                    if (!ip.isNullOrBlank()) {
                        return iface.name to ip
                    }
                }
            }
        }
        return "" to detectBestLocalIp()
    }

    private fun detectInterfaceIpv4(ifaceName: String): String? {
        return try {
            val ni = NetworkInterface.getByName(ifaceName) ?: return null
            ni.inetAddresses?.toList()
                ?.filterIsInstance<Inet4Address>()
                ?.firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
        } catch (_: Exception) {
            null
        }
    }

    private fun detectBestLocalIp(): String {
        return try {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                if (iface.name.startsWith("ap") || iface.name.startsWith("swlan") || iface.name.startsWith("wlan") || iface.name.startsWith("softap")) {
                    val ip = iface.inetAddresses?.toList()
                        ?.filterIsInstance<Inet4Address>()
                        ?.firstOrNull { !it.isLoopbackAddress }
                        ?.hostAddress
                    if (!ip.isNullOrBlank()) return ip
                }
            }
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val ip = iface.inetAddresses?.toList()
                    ?.filterIsInstance<Inet4Address>()
                    ?.firstOrNull { !it.isLoopbackAddress }
                    ?.hostAddress
                if (!ip.isNullOrBlank()) return ip
            }
            activeConfig.gatewayIp
        } catch (_: Exception) {
            activeConfig.gatewayIp
        }
    }

    private fun buildRunningStatusMessage(
        backend: HotspotRuntimeBackend,
        customApplied: Boolean,
        portalUrl: String
    ): String {
        val base = when (backend) {
            HotspotRuntimeBackend.ROOT_HOSTAPD -> "Active via root hostapd + dnsmasq (all configured parameters applied)."
            HotspotRuntimeBackend.ANDROID_LOCAL_ONLY -> {
                if (customApplied) {
                    "Active via Android LocalOnlyHotspot with custom configuration."
                } else {
                    "Active via Android LocalOnlyHotspot (system-assigned SSID/PSK on non-root ROM). Captive Portal & monitoring active."
                }
            }
            HotspotRuntimeBackend.SYSTEM_HOTSPOT_MONITOR -> "Monitoring active system Wi-Fi hotspot."
            HotspotRuntimeBackend.NONE -> "Stopped."
        }
        return if (portalUrl.isNotBlank()) "$base Portal: $portalUrl" else base
    }
}
