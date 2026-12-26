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
import com.wifish.app.model.DetectionCapabilities
import com.wifish.app.model.DeviceCapabilities
import com.wifish.app.model.EventSeverity
import com.wifish.app.model.EventSource
import com.wifish.app.model.HotspotConfig
import com.wifish.app.model.HotspotRunState
import com.wifish.app.model.HotspotRuntimeBackend
import com.wifish.app.model.LiveHotspotState
import com.wifish.app.model.MacFilterMode
import com.wifish.app.model.ProvisioningMode
import com.wifish.app.model.SecurityMode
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

    private var softApMonitor: SoftApClientMonitor? = null

    private val lanAnnouncementListener = LanAnnouncementListener()

    @Volatile
    private var activeApNetwork: ApNetworkInfo? = null
    private val softApKnownStations: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val sessionLastSeenCycle = ConcurrentHashMap<String, Int>()

    @Volatile
    private var monitorCycle: Int = 0

    @Volatile
    private var softApCallbackDetail: String = "Not registered (hotspot not running)"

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

    /**
     * Empirical snapshot of which detection sources actually work on this device/ROM,
     * with plain-language notes. Shown in Diagnostics so "no records" is diagnosable.
     */
    suspend fun probeDetectionCapabilities(): DetectionCapabilities = withContext(Dispatchers.IO) {
        val ap = discoveryMonitor.detectApNetwork()
        val logcatReadable = try {
            discoveryMonitor.probeSystemLogcatReadable()
        } catch (_: Exception) {
            false
        }
        val arpCount = try {
            discoveryMonitor.probeArpEntriesVisible()
        } catch (_: Exception) {
            0
        }
        val rooted = RootShellExecutor.isRootAvailable()
        val shizukuInstalled = ShizukuBridge.isShizukuAppInstalled(appContext)
        val shizukuRunning = shizukuInstalled && ShizukuBridge.isRunning()
        val shizukuAuthorized = shizukuRunning && ShizukuBridge.isAuthorized()
        val softApRegistered = softApMonitor?.isRegistered == true
        val isRunning = _liveState.value.runState == HotspotRunState.RUNNING ||
            _liveState.value.runState == HotspotRunState.STARTING

        val notes = mutableListOf<String>()
        if (shizukuAuthorized) {
            notes += "Shizuku (shell user) is authorized: WiFish reads the full system logcat, `dumpsys wifi` and the neighbor table as uid 2000 - every authentication failure (wrong WPA/WPA2/WPA3 password, blocked attempt) is recorded with MAC + reason code, and every association is recorded in near real time. The entered WPA passphrase itself is never transmitted (only a handshake MIC), so WPA records show MAC/reason rather than plaintext; plaintext is captured on OPEN networks via the portal password gate."
        } else if (!logcatReadable && !rooted) {
            notes += "System logcat (SoftApManager/hostapd authentication failures) is not readable by third-party apps without root/Shizuku. On stock Android a WRONG WPA password therefore leaves no MAC-addressed record — only correct associations (SoftApCallback/ARP) and OPEN-network portal passwords can be captured."
        }
        if (!softApRegistered && isRunning) {
            notes += "SoftApCallback is not registered on this ROM (${softApMonitor?.registrationDetail ?: softApCallbackDetail}). Client detection is relying on the ARP sweep, DHCP leases and log polling."
        }
        if (ap == null) {
            notes += "No AP interface address detected yet. Start the hotspot and check again — the AP subnet is needed to filter neighbor/ARP entries correctly."
        }
        if (arpCount == 0) {
            notes += "ARP/neighbor table currently shows 0 entries from the app sandbox. While the hotspot runs, the active ARP sweep populates it as soon as a client associates and receives an IP."
        }
        if (rooted) {
            notes += "Root is available: hostapd log tailing, hostapd_cli station polling and dumpsys-wifi queries are active and can record wrong-password handshake failures with MAC + reason code."
        }

        DetectionCapabilities(
            softApCallbackRegistered = softApRegistered,
            softApCallbackDetail = softApMonitor?.registrationDetail ?: softApCallbackDetail,
            systemLogcatReadable = logcatReadable,
            arpEntriesVisible = arpCount,
            apInterfaceDetected = ap?.interfaceName.orEmpty(),
            apSubnetDetected = ap?.let { "${it.networkAddress}/${it.prefixLength}" }.orEmpty(),
            rootAvailable = rooted,
            shizukuInstalled = shizukuInstalled,
            shizukuRunning = shizukuRunning,
            shizukuAuthorized = shizukuAuthorized,
            shizukuDetail = ShizukuBridge.statusDetail(appContext),
            lanAnnouncementListening = lanAnnouncementListener.isListening,
            shellBackendLabel = RootShellExecutor.preferredBackendLabel(),
            notes = notes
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

        // Determine the real AP-facing subnet. For root hostapd this is the configured
        // gateway; for Android backends it is the interface that actually serves the AP
        // (NOT the configured gateway, which the system DHCP server ignores, and NOT
        // wlan0's station/uplink address).
        val apNetwork: ApNetworkInfo? = if (targetBackend == HotspotRuntimeBackend.ROOT_HOSTAPD) {
            ApNetworkInfo(
                interfaceName = backendDetails.apInterface,
                ipAddress = config.gatewayIp,
                prefixLength = config.subnetPrefix,
                networkAddress = IpNetworkUtils.networkAddress(config.gatewayIp, config.subnetPrefix) ?: config.gatewayIp
            )
        } else {
            discoveryMonitor.detectApNetwork()
        }

        // Start Captive Portal server if enabled
        var portalUrl = ""
        if (config.captivePortalEnabled) {
            try {
                // Root backend redirects 53 -> 5353 via iptables. Standard backend:
                // bind the redirector directly on UDP 53 when the platform allows it
                // (failure is logged by the server and manual portal URLs still work).
                val dnsPort = if (targetBackend == HotspotRuntimeBackend.ROOT_HOSTAPD) 5353 else 53
                val server = CaptivePortalServer(
                    configProvider = { activeConfig },
                    arpMacLookup = { ip -> discoveryMonitor.lookupMacForIp(ip) },
                    hostnameLookup = { ip -> discoveryMonitor.lookupHostnameForIp(ip) },
                    isClientBlocked = { mac, ip -> isClientCurrentlyBlocked(mac, ip) },
                    onClientVisited = { info -> scope.launch { handlePortalClientVisited(info) } },
                    onWrongPasswordCaptured = { info, entered, attemptNum, autoBlock ->
                        scope.launch { handlePortalWrongPassword(info, entered, attemptNum, autoBlock) }
                    },
                    onClientAuthorized = { info, entered ->
                        scope.launch { handlePortalClientAuthorized(info, entered) }
                    },
                    onServerEvent = { msg -> scope.launch { repository.logEvent(EventSeverity.INFO, "CaptivePortal", msg) } },
                    dnsAnswerIpProvider = {
                        apNetwork?.ipAddress?.takeIf { it.isNotBlank() } ?: backendDetails.gatewayIp
                    }
                )
                val bindHost = if (targetBackend == HotspotRuntimeBackend.ROOT_HOSTAPD) {
                    config.gatewayIp
                } else {
                    "0.0.0.0"
                }
                val actualPort = server.start(bindHost, config.captivePortalPort, dnsPort)
                captivePortalServer = server
                val displayHost = apNetwork?.ipAddress?.takeIf { it.isNotBlank() }
                    ?: backendDetails.gatewayIp.ifBlank { detectBestLocalIp() }
                portalUrl = "http://$displayHost:$actualPort/"
            } catch (e: Exception) {
                Log.e(TAG, "Captive Portal failed to start", e)
                repository.logEvent(EventSeverity.WARNING, "CaptivePortal", "Captive Portal start error: ${e.message}")
            }
        }

        val effectiveGateway = apNetwork?.ipAddress?.takeIf { it.isNotBlank() }
            ?: backendDetails.gatewayIp.ifBlank { detectBestLocalIp() }
        val finalPortalUrl = portalUrl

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
            "Hotspot active via ${targetBackend.label} · SSID: ${backendDetails.ssid} · AP IP: $effectiveGateway" +
                (apNetwork?.let { " · AP subnet ${it.interfaceName} ${it.networkAddress}/${it.prefixLength}" } ?: "")
        )

        // Register SoftApCallback (best effort, via reflection) for non-root backends.
        // This is the only platform source that reports associations (correct-password
        // joins) and blocked attempts in real time, before the client even gets an IP.
        if (targetBackend != HotspotRuntimeBackend.ROOT_HOSTAPD) {
            val monitor = SoftApClientMonitor(
                wifiManager,
                object : SoftApClientListener {
                    override fun onConnectedStations(macAddresses: List<String>) {
                        scope.launch { handleSoftApConnectedStations(macAddresses) }
                    }

                    override fun onDisconnectedStations(macAddresses: List<String>) {
                        scope.launch { macAddresses.forEach { handleSoftApDisconnectedClient(it) } }
                    }

                    override fun onBlockedClientConnecting(macAddress: String, reasonCode: Int) {
                        scope.launch { handleSoftApBlockedClient(macAddress, reasonCode) }
                    }
                }
            )
            val registeredOk = if (targetBackend == HotspotRuntimeBackend.SYSTEM_HOTSPOT_MONITOR) {
                monitor.registerTethered()
            } else {
                monitor.registerLocalOnly()
            }
            softApMonitor = monitor
            softApCallbackDetail = monitor.registrationDetail
            repository.logEvent(
                if (registeredOk) EventSeverity.INFO else EventSeverity.WARNING,
                "SoftApMonitor",
                if (registeredOk) {
                    "SoftApCallback active: associations, disconnects and blocked attempts will be recorded in real time."
                } else {
                    "SoftApCallback unavailable (${monitor.registrationDetail}). Falling back to ARP sweep, DHCP leases and logcat detection."
                }
            )
        } else {
            softApCallbackDetail = "Not needed — root hostapd backend (hostapd_cli/hostapd.log are authoritative)"
        }

        activeApNetwork = apNetwork
        // LAN announcement listener (mDNS/SSDP): associated clients announce
        // themselves on the AP subnet even when SoftApCallback registration is
        // denied by the ROM and the sandbox ARP view is empty.
        try {
            lanAnnouncementListener.start(apNetwork?.interfaceName ?: backendDetails.apInterface) { srcIp, kind ->
                scope.launch { handleLanAnnouncement(srcIp, kind) }
            }
            repository.logEvent(
                EventSeverity.INFO,
                "LanMonitor",
                if (lanAnnouncementListener.isListening) {
                    "LAN announcement listener active (mDNS/SSDP on the AP subnet)."
                } else {
                    "LAN announcement listener could not bind (multicast unavailable); ARP sweep remains active."
                }
            )
        } catch (_: Exception) {
        }

        // Recorder honesty check: OPEN requested but this ROM forced WPA with a
        // system-assigned PSK. The portal still records passwords entered after
        // joining with that PSK, but strangers cannot reach the recorder at all.
        if (config.securityMode == SecurityMode.OPEN &&
            !backendDetails.securityLabel.contains("Open", ignoreCase = true)
        ) {
            repository.logEvent(
                EventSeverity.ALERT,
                "PasswordRecorder",
                "This ROM refused an OPEN hotspot and forced ${backendDetails.securityLabel}. " +
                    "Password Recorder still records passwords entered on the portal page after joining with the shown Wi-Fi password, but anyone who does not know it cannot reach the recorder."
            )
        }
        if (config.securityMode == SecurityMode.OPEN && config.captivePortalEnabled && config.captivePortalPasswordGate) {
            repository.logEvent(
                EventSeverity.INFO,
                "PasswordRecorder",
                "Password Recorder active (OPEN network + portal gate): every password entered at $finalPortalUrl is recorded in Intruders."
            )
        }

        if (config.captivePortalEnabled && config.captivePortalPasswordGate && config.securityMode.requiresPassword) {
            repository.logEvent(
                EventSeverity.WARNING,
                "PortalGate",
                "Captive Portal password gate is ON for a ${config.securityMode.label} network: wrong Wi-Fi passwords are entered before joining and never reach the portal, so no plaintext is captured there. Portal plaintext capture works on OPEN networks (portal acts as the lock). On WPA networks, wrong-password detail requires root hostapd logs or a privileged (root/Shizuku) system logcat; correct associations are recorded via SoftApCallback/ARP/LAN announcements."
            )
        }

        startMonitoringLoop(
            targetBackend == HotspotRuntimeBackend.ROOT_HOSTAPD,
            backendDetails.apInterface,
            effectiveGateway,
            targetBackend,
            apNetwork
        )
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

        try { lanAnnouncementListener.stop() } catch (_: Exception) {}
        activeApNetwork = null

        try { softApMonitor?.unregister() } catch (_: Exception) {}
        softApMonitor = null
        softApKnownStations.clear()
        sessionLastSeenCycle.clear()
        softApCallbackDetail = "Not registered (hotspot not running)"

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

    private fun startMonitoringLoop(
        isRootBackend: Boolean,
        apInterface: String,
        gatewayIp: String,
        backend: HotspotRuntimeBackend,
        apNetwork: ApNetworkInfo?
    ) {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            discoveryMonitor.acquireMulticast()
            // Probe once whether system logcat is readable at all (non-root third-party
            // apps normally only see their own lines). Surfaced in Diagnostics so a
            // "no wrong-password records" state is explainable rather than silent.
            var logcatReadable = try {
                discoveryMonitor.probeSystemLogcatReadable()
            } catch (_: Exception) {
                false
            }
            var cycle = 0
            while (isActive) {
                monitorCycle = cycle
                // Re-probe logcat readability periodically: the user may grant
                // Shizuku/root mid-session from Settings.
                if (cycle % 12 == 6) {
                    logcatReadable = try {
                        discoveryMonitor.probeSystemLogcatReadable()
                    } catch (_: Exception) {
                        logcatReadable
                    }
                }
                try {
                    // 1. Poll ARP / dnsmasq / hostapd STAs (+ dumpsys wifi every 4th cycle when rooted)
                    val clients = discoveryMonitor.pollSubnetClients(
                        apInterface = apInterface,
                        gatewayIp = gatewayIp,
                        isRootBackend = isRootBackend,
                        apNetwork = apNetwork,
                        backend = backend,
                        includeDumpsys = (cycle % 4 == 0)
                    )
                    clients.forEach { discovered ->
                        handleDiscoveredSubnetClient(discovered)
                    }

                    // 1b. Active ARP sweep so associated-but-silent clients appear in the
                    // neighbor table by the next cycle. Throttled when the only detected
                    // interface is wlan0 (that would sweep the uplink LAN).
                    val sweepDue = apNetwork != null && (apNetwork.interfaceName != "wlan0" || cycle % 4 == 0)
                    if (sweepDue) {
                        try {
                            discoveryMonitor.triggerArpSweep(apNetwork)
                        } catch (_: Exception) {
                        }
                    }

                    // 2. Poll hostapd / dnsmasq logs (root backend, offset-based tail: exactly-once lines)
                    if (isRootBackend) {
                        val rootLogs = discoveryMonitor.pollRootLogLines()
                        rootLogs.forEach { (line, source) ->
                            HostapdLogParser.parseLogLine(line, source)?.let { parsed ->
                                handleParsedWifiEvent(parsed)
                            }
                        }
                    }

                    // 3. System logcat every cycle for SoftApManager/hostapd auth failures.
                    // threadtime lines carry timestamps, so repeat attempts dedupe safely.
                    val logLines = discoveryMonitor.pollSystemLogcatLines()
                    logLines.forEach { line ->
                        if (seenLogLines.add(line)) {
                            HostapdLogParser.parseLogLine(line, EventSource.LOGCAT)?.let { parsed ->
                                handleParsedWifiEvent(parsed)
                            }
                        }
                    }
                    pruneSeenLogLines()

                    // 4. Expire clients that vanished from every detection source.
                    expireStaleSessionClients(cycle)

                    // 5. Refresh counters + live detection status shown on the Dashboard.
                    refreshMetricsCounts()
                    updateMonitorStatus(cycle, clients.size, apNetwork, backend, logcatReadable, isRootBackend)
                    if (cycle % 12 == 11) {
                        repository.logEvent(
                            EventSeverity.DEBUG,
                            "Monitor",
                            buildMonitorStatusText(cycle, clients.size, apNetwork, backend, logcatReadable, isRootBackend)
                        )
                    }
                    cycle++
                } catch (e: Exception) {
                    Log.w(TAG, "Monitor cycle error: ${e.message}")
                    try {
                        repository.logEvent(EventSeverity.WARNING, "Monitor", "Monitor cycle error: ${e.message}")
                    } catch (_: Exception) {
                    }
                }
                delay(2500L)
            }
        }
    }

    private fun pruneSeenLogLines() {
        try {
            if (seenLogLines.size > 2000) {
                val toRemove = seenLogLines.take(1000).toList()
                seenLogLines.removeAll(toRemove.toSet())
            }
        } catch (_: Exception) {
        }
    }

    private fun buildMonitorStatusText(
        cycle: Int,
        discoveredCount: Int,
        apNetwork: ApNetworkInfo?,
        backend: HotspotRuntimeBackend,
        logcatReadable: Boolean,
        isRootBackend: Boolean
    ): String {
        val apText = apNetwork?.let { "ARP ${it.interfaceName} ${it.networkAddress}/${it.prefixLength}" }
            ?: "ARP (AP subnet undetected)"
        val softApText = if (softApMonitor?.isRegistered == true) "SoftApCallback ON" else "SoftApCallback OFF"
        val logText = when {
            isRootBackend -> "hostapd log ON"
            logcatReadable -> "logcat ON (${RootShellExecutor.preferredBackendLabel()})"
            else -> "logcat blocked (sandbox) - enable Shizuku/root for failed-attempt capture"
        }
        val lanText = if (lanAnnouncementListener.isListening) "LAN announce ON" else "LAN announce OFF"
        val portalText = if (captivePortalServer?.isRunning == true) {
            "portal :${captivePortalServer?.httpPort}"
        } else {
            "portal OFF"
        }
        return "Scan #$cycle · $apText: $discoveredCount client(s) · $softApText · $logText · $lanText · $portalText"
    }

    private fun updateMonitorStatus(
        cycle: Int,
        discoveredCount: Int,
        apNetwork: ApNetworkInfo?,
        backend: HotspotRuntimeBackend,
        logcatReadable: Boolean,
        isRootBackend: Boolean
    ) {
        _liveState.update {
            it.copy(
                monitorStatus = buildMonitorStatusText(cycle, discoveredCount, apNetwork, backend, logcatReadable, isRootBackend),
                lastScanMs = System.currentTimeMillis(),
                lastScanClientCount = discoveredCount
            )
        }
    }

    private suspend fun expireStaleSessionClients(currentCycle: Int) {
        val staleKeys = sessionLastSeenCycle.entries
            .filter { currentCycle - it.value > 10 }
            .map { it.key }
        if (staleKeys.isEmpty()) return
        val clients = repository.getAllClientsSnapshot()
        staleKeys.forEach { key ->
            sessionLastSeenCycle.remove(key)
            knownSeenIps.remove(key)
            val match = clients.firstOrNull {
                it.macAddress == key ||
                    IpNetworkUtils.normalizeMac(it.macAddress) == IpNetworkUtils.normalizeMac(key) ||
                    it.ipAddress == key
            } ?: return@forEach
            if (match.isOnline && match.authStatus != ClientAuthStatus.BLOCKED) {
                repository.updateClientStatusOnline(match.macAddress, false)
                repository.recordConnectionAttempt(
                    ConnectionAttempt(
                        ssid = activeConfig.ssid,
                        macAddress = match.macAddress,
                        ipAddress = match.ipAddress,
                        hostname = match.hostname,
                        vendor = match.vendor,
                        isRandomizedMac = match.isRandomizedMac,
                        attemptType = AttemptType.DISCONNECTED,
                        reasonDescription = "Client no longer visible on AP",
                        detailSummary = "No ARP/STA/portal activity for ~30s — marked offline",
                        source = EventSource.SYSTEM
                    )
                )
                repository.logEvent(
                    EventSeverity.INFO,
                    "Monitor",
                    "Client offline (no longer detected): ${match.macAddress} (${match.vendor})"
                )
            }
        }
        refreshMetricsCounts()
    }

    private suspend fun handleSoftApConnectedStations(macAddresses: List<String>) {
        val cfg = activeConfig
        val current = macAddresses
            .map { IpNetworkUtils.normalizeMac(it) }
            .filter { IpNetworkUtils.isValidMac(it) && !IpNetworkUtils.isBroadcastOrZeroMac(it) }
            .toSet()
        val previous = softApKnownStations.toSet()
        val gone = previous - current
        val newOnes = current - previous
        softApKnownStations.clear()
        softApKnownStations.addAll(current)

        gone.forEach { mac ->
            disconnectSessionClient(
                macAddress = mac,
                reasonDescription = "Client disconnected (SoftApCallback)",
                detailSummary = "Station $mac no longer associated to the Soft AP"
            )
        }

        newOnes.forEach { mac ->
            val vendor = OuiDatabase.lookupVendor(mac)
            val ip = discoveryMonitor.lookupIpForMac(mac)
            val isFirstInSession = knownSeenIps.add(mac)
            val client = repository.upsertClientSeen(
                macAddress = mac,
                ipAddress = ip,
                authStatus = if (cfg.captivePortalEnabled && cfg.captivePortalPasswordGate) {
                    ClientAuthStatus.PORTAL_PENDING
                } else {
                    ClientAuthStatus.CONNECTED
                },
                incrementConnection = true
            )
            sessionLastSeenCycle[mac] = monitorCycle
            if (isFirstInSession) {
                repository.recordConnectionAttempt(
                    ConnectionAttempt(
                        ssid = cfg.ssid,
                        macAddress = client.macAddress,
                        ipAddress = client.ipAddress,
                        hostname = client.hostname,
                        vendor = client.vendor.ifBlank { vendor },
                        isRandomizedMac = client.isRandomizedMac,
                        deviceInfo = "${client.deviceType} · ${client.osInfo}",
                        attemptType = AttemptType.AUTH_SUCCESS,
                        reasonDescription = "Device associated to Soft AP (correct Wi-Fi password)",
                        detailSummary = "Associated via SoftApCallback · MAC $mac" +
                            (if (client.ipAddress.isNotBlank()) " · IP ${client.ipAddress}" else " · IP pending DHCP"),
                        source = EventSource.SYSTEM
                    )
                )
                repository.logEvent(
                    EventSeverity.INFO,
                    "SoftApMonitor",
                    "Device associated (correct Wi-Fi password): $mac (${client.vendor})" +
                        (if (client.ipAddress.isNotBlank()) " at ${client.ipAddress}" else "")
                )
                if (cfg.notifyOnNewClient) {
                    _alerts.tryEmit(
                        HotspotAlert.NewClient(client.macAddress, client.ipAddress, client.hostname, client.vendor)
                    )
                }
            }
        }

        if (newOnes.isNotEmpty() || gone.isNotEmpty()) {
            refreshMetricsCounts()
        }
    }

    private suspend fun handleSoftApDisconnectedClient(macAddress: String) {
        val mac = IpNetworkUtils.normalizeMac(macAddress)
        if (!IpNetworkUtils.isValidMac(mac)) return
        softApKnownStations.remove(mac)
        disconnectSessionClient(
            macAddress = mac,
            reasonDescription = "Client disconnected (SoftApCallback)",
            detailSummary = "Station $mac disconnected from the Soft AP"
        )
        refreshMetricsCounts()
    }

    private suspend fun disconnectSessionClient(
        macAddress: String,
        reasonDescription: String,
        detailSummary: String
    ) {
        val mac = IpNetworkUtils.normalizeMac(macAddress)
        sessionLastSeenCycle.remove(mac)
        knownSeenIps.remove(mac)
        val clients = repository.getAllClientsSnapshot()
        val match = clients.firstOrNull { IpNetworkUtils.normalizeMac(it.macAddress) == mac }
        repository.updateClientStatusOnline(mac, false)
        if (match != null && match.isOnline) {
            repository.recordConnectionAttempt(
                ConnectionAttempt(
                    ssid = activeConfig.ssid,
                    macAddress = match.macAddress,
                    ipAddress = match.ipAddress,
                    hostname = match.hostname,
                    vendor = match.vendor,
                    isRandomizedMac = match.isRandomizedMac,
                    attemptType = AttemptType.DISCONNECTED,
                    reasonDescription = reasonDescription,
                    detailSummary = detailSummary,
                    source = EventSource.SYSTEM
                )
            )
        }
    }

    private suspend fun handleSoftApBlockedClient(macAddress: String, reasonCode: Int) {
        val cfg = activeConfig
        val mac = IpNetworkUtils.normalizeMac(macAddress)
        if (!IpNetworkUtils.isValidMac(mac)) return
        val reasonText = when (reasonCode) {
            1 -> "Maximum number of connected clients reached"
            2 -> "Client is not authorized (allowlist)"
            else -> "Blocked by Soft AP (reason $reasonCode)"
        }
        val client = repository.upsertClientSeen(
            macAddress = mac,
            authStatus = ClientAuthStatus.BLOCKED,
            incrementFailedAuth = true
        )
        sessionLastSeenCycle[mac] = monitorCycle
        repository.recordConnectionAttempt(
            ConnectionAttempt(
                ssid = cfg.ssid,
                macAddress = client.macAddress,
                ipAddress = client.ipAddress,
                hostname = client.hostname,
                vendor = client.vendor,
                isRandomizedMac = client.isRandomizedMac,
                attemptType = AttemptType.BLOCKED_BY_MAC_FILTER,
                reasonCode = reasonCode,
                reasonDescription = "Connect attempt blocked by Soft AP",
                detailSummary = "Blocked connection attempt: $reasonText",
                source = EventSource.SYSTEM
            )
        )
        repository.logEvent(
            EventSeverity.WARNING,
            "SoftApMonitor",
            "Blocked connection attempt from $mac (${client.vendor}): $reasonText"
        )
        refreshMetricsCounts()
    }

    private suspend fun handleDiscoveredSubnetClient(discovered: DiscoveredSubnetClient) {
        val cfg = activeConfig
        val clientKey = discovered.macAddress.ifBlank { discovered.ipAddress }
        // STALE neighbor entries mean "was reachable a while ago". Do not refresh
        // last-seen for them, otherwise departed clients look online forever and
        // the stale-session expiry below can never fire.
        if (discovered.neighState.equals("STALE", ignoreCase = true) && knownSeenIps.contains(clientKey)) {
            return
        }
        val isNewInSession = knownSeenIps.add(clientKey)
        val isBlocked = isClientCurrentlyBlocked(discovered.macAddress, discovered.ipAddress)

        if (isBlocked) {
            sessionLastSeenCycle[clientKey] = monitorCycle
            if (isNewInSession) {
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
            }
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
                    detailSummary = "Discovered ${entity.vendor} (${entity.ipAddress.ifBlank { "no IP yet" }}) via ${discovered.source.label}" +
                        (if (discovered.neighState.isNotBlank()) " · neighbor ${discovered.neighState}" else ""),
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
                    incrementWrongPassword = cfg.captureWrongPasswords
                )
                sessionLastSeenCycle[event.macAddress] = monitorCycle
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
                if (cfg.captureWrongPasswords) {
                    repository.recordWrongPassword(wrongRecord)
                }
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
                if (cfg.notifyOnWrongPassword && cfg.captureWrongPasswords) {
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
                knownSeenIps.add(event.macAddress)
                sessionLastSeenCycle[event.macAddress] = monitorCycle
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
                // Logcat-only associations must still materialize a client row,
                // otherwise a correctly-joined device can be invisible in Clients
                // on ROMs where ARP/SoftApCallback expose nothing to the sandbox.
                if (event.attemptType == AttemptType.AUTH_SUCCESS || event.attemptType == AttemptType.ASSOCIATION) {
                    val assocStatus = when {
                        event.attemptType == AttemptType.AUTH_SUCCESS -> ClientAuthStatus.CONNECTED
                        cfg.captivePortalEnabled && cfg.captivePortalPasswordGate -> ClientAuthStatus.PORTAL_PENDING
                        else -> ClientAuthStatus.CONNECTED
                    }
                    repository.upsertClientSeen(
                        macAddress = event.macAddress,
                        authStatus = assocStatus,
                        incrementConnection = event.attemptType == AttemptType.AUTH_SUCCESS
                    )
                    knownSeenIps.add(event.macAddress)
                    sessionLastSeenCycle[event.macAddress] = monitorCycle
                }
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
                    event.macAddress?.takeIf { it.isNotBlank() }?.let { mac ->
                        sessionLastSeenCycle[mac] = monitorCycle
                    }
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

    /**
     * A device on the AP subnet announced itself (mDNS/SSDP). This proves a
     * client is present even when SoftApCallback registration was denied and
     * the sandbox ARP view is empty. Recorded once per client per session.
     */
    private suspend fun handleLanAnnouncement(srcIp: String, kind: String) {
        val cfg = activeConfig
        if (srcIp.isBlank()) return
        if (srcIp in discoveryMonitor.ownIpAddresses()) return
        if (srcIp == _liveState.value.gatewayIp) return
        val apNet = activeApNetwork
        if (apNet != null && !IpNetworkUtils.sameSubnet(srcIp, apNet.networkAddress, apNet.prefixLength)) return

        val mac = discoveryMonitor.lookupMacForIp(srcIp).orEmpty()
        val clientKey = mac.ifBlank { srcIp }
        val isNewInSession = knownSeenIps.add(clientKey)
        sessionLastSeenCycle[clientKey] = monitorCycle
        val isBlocked = isClientCurrentlyBlocked(mac, srcIp)

        val entity = repository.upsertClientSeen(
            macAddress = mac,
            ipAddress = srcIp,
            hostname = discoveryMonitor.lookupHostnameForIp(srcIp).orEmpty(),
            authStatus = when {
                isBlocked -> ClientAuthStatus.BLOCKED
                cfg.captivePortalEnabled && cfg.captivePortalPasswordGate -> ClientAuthStatus.PORTAL_PENDING
                else -> ClientAuthStatus.CONNECTED
            },
            incrementConnection = isNewInSession && !isBlocked
        )
        if (isNewInSession) {
            repository.recordConnectionAttempt(
                ConnectionAttempt(
                    ssid = cfg.ssid,
                    macAddress = entity.macAddress,
                    ipAddress = srcIp,
                    hostname = entity.hostname,
                    vendor = entity.vendor,
                    isRandomizedMac = entity.isRandomizedMac,
                    deviceInfo = "${entity.deviceType} · ${entity.osInfo}",
                    attemptType = if (isBlocked) AttemptType.BLOCKED_BY_MAC_FILTER else AttemptType.PROBE_SCAN_DETECTED,
                    reasonDescription = if (isBlocked) "Blocked device active on hotspot network" else "Device detected on hotspot network via LAN announcement",
                    detailSummary = "$kind announcement from $srcIp" +
                        (if (mac.isNotBlank()) " · MAC $mac" else " · MAC unresolved (ARP pending)") +
                        " · ${entity.vendor}",
                    source = EventSource.LAN_ANNOUNCEMENT
                )
            )
            repository.logEvent(
                EventSeverity.INFO,
                "LanMonitor",
                "Device present on AP subnet: ${mac.ifBlank { srcIp }} ($kind announcement from $srcIp · ${entity.vendor})"
            )
            if (!isBlocked && cfg.notifyOnNewClient) {
                _alerts.tryEmit(HotspotAlert.NewClient(entity.macAddress, srcIp, entity.hostname, entity.vendor))
            }
            refreshMetricsCounts()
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
        sessionLastSeenCycle[client.macAddress.ifBlank { info.ipAddress }] = monitorCycle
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
        if (!cfg.captureWrongPasswords) {
            // Password capture explicitly disabled in settings: record that a wrong
            // password was entered, but never store/display the entered value.
            val gateClient = repository.upsertClientSeen(
                macAddress = info.macAddress,
                ipAddress = info.ipAddress,
                hostname = info.hostname,
                userAgent = info.userAgent,
                authStatus = ClientAuthStatus.PORTAL_PENDING,
                incrementFailedAuth = true,
                incrementWrongPassword = false
            )
            sessionLastSeenCycle[gateClient.macAddress.ifBlank { info.ipAddress }] = monitorCycle
            repository.recordConnectionAttempt(
                ConnectionAttempt(
                    ssid = cfg.ssid,
                    macAddress = gateClient.macAddress,
                    ipAddress = info.ipAddress,
                    hostname = info.hostname,
                    vendor = info.vendor,
                    isRandomizedMac = info.isRandomizedMac,
                    deviceInfo = "${info.deviceType} · ${info.osInfo}",
                    attemptType = AttemptType.AUTH_FAILED_WRONG_PASSWORD,
                    reasonCode = 15,
                    reasonDescription = "Incorrect password submitted on Captive Portal",
                    detailSummary = "Incorrect portal password entered by ${info.ipAddress} (${info.osInfo}) — value not stored (capture disabled in settings)",
                    source = EventSource.CAPTIVE_PORTAL
                )
            )
            repository.logEvent(
                EventSeverity.WARNING,
                "WrongPassword",
                "Incorrect portal password entered by ${info.ipAddress} (${info.vendor} · ${info.osInfo}) — value not stored because password capture is disabled"
            )
            refreshMetricsCounts()
            return
        }
        val client = repository.upsertClientSeen(
            macAddress = info.macAddress,
            ipAddress = info.ipAddress,
            hostname = info.hostname,
            userAgent = info.userAgent,
            authStatus = if (shouldAutoBlock) ClientAuthStatus.BLOCKED else ClientAuthStatus.PORTAL_PENDING,
            incrementFailedAuth = true,
            incrementWrongPassword = true
        )
        sessionLastSeenCycle[client.macAddress.ifBlank { info.ipAddress }] = monitorCycle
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

    private suspend fun handlePortalClientAuthorized(info: PortalClientInfo, enteredPassword: String) {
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
        sessionLastSeenCycle[client.macAddress.ifBlank { info.ipAddress }] = monitorCycle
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
                detailSummary = if (enteredPassword.isNotBlank() && cfg.captivePortalPasswordGate) {
                    "Correct password '$enteredPassword' entered via Captive Portal by ${info.ipAddress} (${info.osInfo})"
                } else {
                    "Client authorized via Captive Portal by ${info.ipAddress} (${info.osInfo})"
                },
                source = EventSource.CAPTIVE_PORTAL
            )
        )
        repository.logEvent(
            EventSeverity.INFO,
            "CaptivePortal",
            if (enteredPassword.isNotBlank() && cfg.captivePortalPasswordGate) {
                "Client authorized with correct portal password '$enteredPassword': ${info.ipAddress} (${info.vendor} · ${info.osInfo})"
            } else {
                if (enteredPassword.isNotBlank() && cfg.captivePortalPasswordGate) {
                "Client authorized with correct portal password '$enteredPassword': ${info.ipAddress} (${info.vendor} · ${info.osInfo})"
            } else {
                "Client authorized: ${info.ipAddress} (${info.vendor} · ${info.osInfo})"
            }
            }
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
        // Prefer the properly ranked AP-network detection (ap*/swlan*/softap*/wlan1
        // before the wlan0 station interface). wlan0 is only returned when it is the
        // sole candidate, matching detectApNetwork's fallback semantics.
        discoveryMonitor.detectApNetwork()?.let { ap ->
            return ap.interfaceName to ap.ipAddress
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
