package com.wifish.app.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wifish.app.WiFishApplication
import com.wifish.app.engine.DeviceFingerprintAnalyzer
import com.wifish.app.engine.HostapdConfigGenerator
import com.wifish.app.engine.IpNetworkUtils
import com.wifish.app.engine.RootEnvironmentInfo
import com.wifish.app.engine.RootShellExecutor
import com.wifish.app.engine.ShizukuBridge
import com.wifish.app.model.ConnectedClient
import com.wifish.app.model.ConnectionAttempt
import com.wifish.app.model.DetectionCapabilities
import com.wifish.app.model.DeviceCapabilities
import com.wifish.app.model.EventSeverity
import com.wifish.app.model.HotspotConfig
import com.wifish.app.model.HotspotEvent
import com.wifish.app.model.HotspotProfile
import com.wifish.app.model.HotspotRunState
import com.wifish.app.model.LiveHotspotState
import com.wifish.app.model.MacFilterMode
import com.wifish.app.model.MacFilterRule
import com.wifish.app.model.WrongPasswordRecord
import com.wifish.app.model.SecurityMode
import com.wifish.app.service.HotspotMonitorService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WiFishViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WiFishApplication
    val repository = app.repository
    val controller = app.hotspotController

    val liveState: StateFlow<LiveHotspotState> = controller.liveState

    val profiles: StateFlow<List<HotspotProfile>> = repository.profiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val clients: StateFlow<List<ConnectedClient>> = repository.clients
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val attempts: StateFlow<List<ConnectionAttempt>> = repository.recentAttempts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val wrongPasswords: StateFlow<List<WrongPasswordRecord>> = repository.recentWrongPasswords
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val macRules: StateFlow<List<MacFilterRule>> = repository.macRules
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val events: StateFlow<List<HotspotEvent>> = repository.recentEvents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _draftConfig = MutableStateFlow(HotspotConfig())
    val draftConfig: StateFlow<HotspotConfig> = _draftConfig.asStateFlow()

    private val _validationErrors = MutableStateFlow<List<String>>(emptyList())
    val validationErrors: StateFlow<List<String>> = _validationErrors.asStateFlow()

    private val _capabilities = MutableStateFlow(DeviceCapabilities())
    val capabilities: StateFlow<DeviceCapabilities> = _capabilities.asStateFlow()

    private val _rootEnvInfo = MutableStateFlow<RootEnvironmentInfo?>(null)
    val rootEnvInfo: StateFlow<RootEnvironmentInfo?> = _rootEnvInfo.asStateFlow()

    private val _detectionCapabilities = MutableStateFlow(DetectionCapabilities())
    val detectionCapabilities: StateFlow<DetectionCapabilities> = _detectionCapabilities.asStateFlow()

    private val _darkTheme = MutableStateFlow(true)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _userMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val userMessages: SharedFlow<String> = _userMessages.asSharedFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    init {
        // Refresh detection diagnostics as soon as the user answers Shizuku's
        // permission dialog (granted from Settings -> Detection Sources).
        try {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener { _, grantResult ->
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    ShizukuBridge.isAuthorized(forceRefresh = true)
                    viewModelScope.launch {
                        _detectionCapabilities.value = controller.probeDetectionCapabilities()
                    }
                    emitMessage("Shizuku authorized - shell-level attempt capture is now active.")
                }
            }
        } catch (_: Throwable) {
            // Shizuku not present/running: the Settings buttons surface the state.
        }
        viewModelScope.launch {
            repository.ensureDefaultProfilesSeeded()
            val active = repository.getActiveConfig()
            _draftConfig.value = active
            _validationErrors.value = active.validate()
            refreshCapabilities()
            controller.refreshMetricsCounts()
        }
    }

    fun updateDraftConfig(transform: (HotspotConfig) -> HotspotConfig) {
        val updated = transform(_draftConfig.value)
        _draftConfig.value = updated
        _validationErrors.value = updated.validate()
    }

    fun loadProfile(profileId: Long) {
        viewModelScope.launch {
            val cfg = repository.selectProfile(profileId)
            if (cfg != null) {
                _draftConfig.value = cfg
                _validationErrors.value = cfg.validate()
                emitMessage("Loaded profile '${cfg.profileName}'")
            }
        }
    }

    fun saveDraftProfile(asNewProfile: Boolean = false) {
        viewModelScope.launch {
            val cfg = _draftConfig.value
            val errs = cfg.validate()
            _validationErrors.value = errs
            if (errs.isNotEmpty()) {
                emitMessage("Fix validation errors: ${errs.first()}")
                return@launch
            }
            val newId = repository.saveConfigAsActive(cfg, forceNewProfile = asNewProfile)
            _draftConfig.update { it.copy(profileId = newId) }
            emitMessage(if (asNewProfile) "Saved new profile '${cfg.profileName}'" else "Saved profile '${cfg.profileName}'")
        }
    }

    fun deleteProfile(profileId: Long) {
        viewModelScope.launch {
            repository.deleteProfile(profileId)
            val active = repository.getActiveConfig()
            _draftConfig.value = active
            emitMessage("Profile deleted")
        }
    }

    fun generateStrongPassword() {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#\$%&*"
        val generated = (1..14).map { chars.random() }.joinToString("")
        updateDraftConfig { it.copy(password = generated) }
        emitMessage("Generated strong 14-character passphrase")
    }

    fun applyGatewayAndAutoDhcp(gatewayIp: String, subnetPrefix: Int) {
        val (start, end) = IpNetworkUtils.suggestedDhcpRange(gatewayIp, subnetPrefix)
        updateDraftConfig {
            it.copy(
                gatewayIp = gatewayIp,
                subnetPrefix = subnetPrefix,
                dhcpStartIp = start,
                dhcpEndIp = end
            )
        }
    }

    fun startHotspot(configOverride: HotspotConfig? = null) {
        val target = configOverride ?: _draftConfig.value
        viewModelScope.launch {
            val errs = target.validate()
            _validationErrors.value = errs
            if (errs.isNotEmpty()) {
                emitMessage(errs.first())
                return@launch
            }
            _isBusy.value = true
            val savedId = repository.saveConfigAsActive(target)
            val savedCfg = target.copy(profileId = savedId)
            _draftConfig.value = savedCfg

            val res = controller.startHotspot(savedCfg)
            _isBusy.value = false
            if (res.isSuccess) {
                HotspotMonitorService.start(getApplication())
                emitMessage("Hotspot '${savedCfg.ssid}' is now active!")
            } else {
                emitMessage(res.exceptionOrNull()?.message ?: "Unable to start hotspot")
            }
        }
    }

    fun stopHotspot() {
        viewModelScope.launch {
            _isBusy.value = true
            controller.stopHotspot()
            HotspotMonitorService.stop(getApplication())
            _isBusy.value = false
            emitMessage("Hotspot stopped")
        }
    }

    fun restartHotspot() {
        val target = _draftConfig.value
        viewModelScope.launch {
            _isBusy.value = true
            val res = controller.restartHotspot(target)
            _isBusy.value = false
            if (res.isSuccess) {
                HotspotMonitorService.start(getApplication())
                emitMessage("Hotspot restarted")
            } else {
                emitMessage(res.exceptionOrNull()?.message ?: "Restart failed")
            }
        }
    }

    fun toggleHotspot() {
        if (liveState.value.runState == HotspotRunState.RUNNING || liveState.value.runState == HotspotRunState.STARTING) {
            stopHotspot()
        } else {
            startHotspot()
        }
    }

    fun openSystemHotspotSettings(context: Context) {
        try {
            val intent = Intent("android.settings.TETHERING_SETTINGS").apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                val fallback = Intent(Settings.ACTION_WIRELESS_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(fallback)
            } catch (e: Exception) {
                emitMessage("Could not open Android settings: ${e.message}")
            }
        }
    }

    fun setClientBlocked(macAddress: String, blocked: Boolean) {
        viewModelScope.launch {
            repository.setClientBlocked(macAddress, blocked, if (blocked) "Blocked by administrator" else "Unblocked by administrator")
            emitMessage(if (blocked) "Blocked $macAddress" else "Unblocked $macAddress")
            controller.refreshMetricsCounts()
        }
    }

    fun authorizeClient(macAddress: String, authorize: Boolean) {
        viewModelScope.launch {
            if (authorize) {
                repository.authorizeClientMac(macAddress)
                emitMessage("Authorized $macAddress")
            } else {
                repository.revokeClientAuthorization(macAddress)
                emitMessage("Revoked portal authorization for $macAddress")
            }
            controller.refreshMetricsCounts()
        }
    }

    fun updateClientLabel(macAddress: String, label: String, notes: String) {
        viewModelScope.launch {
            repository.updateClientLabel(macAddress, label, notes)
            emitMessage("Saved device label for $macAddress")
        }
    }

    fun disconnectClient(macAddress: String) {
        viewModelScope.launch {
            val ok = controller.disconnectClientRoot(macAddress)
            emitMessage(if (ok) "Disconnected $macAddress" else "Disconnect requires root hostapd mode")
        }
    }

    fun deleteClient(clientId: Long) {
        viewModelScope.launch {
            repository.deleteClient(clientId)
            controller.refreshMetricsCounts()
            emitMessage("Client removed from records")
        }
    }

    fun addMacRule(macAddress: String, ruleType: MacFilterMode, label: String, reason: String) {
        viewModelScope.launch {
            val res = repository.addMacRule(macAddress, ruleType, label, reason)
            if (res.isSuccess) {
                emitMessage("Added ${ruleType.label} rule for ${IpNetworkUtils.normalizeMac(macAddress)}")
                controller.refreshMetricsCounts()
            } else {
                emitMessage(res.exceptionOrNull()?.message ?: "Invalid MAC address")
            }
        }
    }

    fun deleteMacRule(ruleId: Long) {
        viewModelScope.launch {
            repository.deleteMacRule(ruleId)
            emitMessage("MAC rule deleted")
            controller.refreshMetricsCounts()
        }
    }

    fun clearAllLogsAndAlerts() {
        viewModelScope.launch {
            repository.clearAllLogsAndAlerts()
            controller.refreshMetricsCounts()
            emitMessage("Cleared attempts, wrong passwords, and event logs")
        }
    }

    fun clearAllClients() {
        viewModelScope.launch {
            repository.clearAllClients()
            controller.refreshMetricsCounts()
            emitMessage("Cleared client history")
        }
    }

    fun deleteWrongPasswordRecord(id: Long) {
        viewModelScope.launch {
            repository.deleteWrongPassword(id)
            controller.refreshMetricsCounts()
        }
    }

    fun testRootAccess() {
        viewModelScope.launch {
            _isBusy.value = true
            // Bypass the 30s/60s probe caches: the user may have just granted root.
            _rootEnvInfo.value = withContext(Dispatchers.IO) { RootShellExecutor.probeRootEnvironment(forceRefresh = true) }
            _capabilities.value = controller.probeDeviceCapabilities()
            _detectionCapabilities.value = controller.probeDetectionCapabilities()
            _isBusy.value = false
            val env = _rootEnvInfo.value
            if (env?.isRootAvailable == true) {
                emitMessage("Root granted! Binaries: ${listOfNotNull(env.hostapdPath?.let { "hostapd" }, env.dnsmasqPath?.let { "dnsmasq" }, env.iptablesPath?.let { "iptables" }).joinToString().ifBlank { "none detected" }}")
            } else {
                emitMessage("Root (su) is not available on this device. Standard Android mode works without root.")
            }
        }
    }

    fun refreshCapabilities() {
        viewModelScope.launch {
            // Root probing spawns `su` processes and must never run on the main thread.
            _rootEnvInfo.value = withContext(Dispatchers.IO) { RootShellExecutor.probeRootEnvironment() }
            _capabilities.value = controller.probeDeviceCapabilities()
            _detectionCapabilities.value = controller.probeDetectionCapabilities()
        }
    }

    /**
     * One-tap Password Recorder: starts the OPEN + portal-gate honeypot profile.
     * Recorder-critical fields are always re-enforced (OPEN security, portal gate
     * ON, password capture ON, port 80, no auto-block) while the profile's SSID
     * and portal password are preserved, so every password clients type on the
     * portal page - correct or incorrect - is recorded in Intruders.
     */
    fun startPasswordRecorder() {
        viewModelScope.launch {
            val seeded = repository.getProfileByName("Password-Capture Honeypot")?.config
            val base = seeded ?: HotspotConfig.passwordRecorderHoneypot()
            val recorder = base.copy(
                securityMode = SecurityMode.OPEN,
                captivePortalEnabled = true,
                captivePortalPasswordGate = true,
                captivePortalPort = 80,
                captivePortalTitle = base.captivePortalTitle.ifBlank { "WiFish Guest Access" },
                captureWrongPasswords = true,
                notifyOnNewClient = true,
                notifyOnWrongPassword = true,
                autoBlockThreshold = 0
            )
            _draftConfig.value = recorder
            emitMessage("Password Recorder starting: OPEN network '${recorder.ssid}' - every password typed on the portal page will be recorded in Intruders.")
            startHotspot(recorder)
        }
    }

    fun requestShizukuPermission() {
        viewModelScope.launch(Dispatchers.IO) {
            ShizukuBridge.isAuthorized(forceRefresh = true)
        }
        ShizukuBridge.requestPermission()
        viewModelScope.launch {
            kotlinx.coroutines.delay(2000L)
            _detectionCapabilities.value = controller.probeDetectionCapabilities()
        }
        emitMessage("Shizuku permission requested - approve the Shizuku dialog, then tap Refresh in Detection Sources.")
    }

    fun openShizukuApp(context: Context) {
        val opened = ShizukuBridge.openShizukuApp(context)
        if (!opened) {
            emitMessage("Shizuku app not found. Install it (moe.shizuku.privileged.api), activate it once via ADB, then return here.")
        }
    }

    fun runSimulatedWrongPassword() {
        viewModelScope.launch {
            val msg = controller.runSimulatedIntruderScenario(useLivePortalIfRunning = true)
            emitMessage(msg)
        }
    }

    fun runSimulatedConnectedClient() {
        viewModelScope.launch {
            val msg = controller.runSimulatedConnectedClient()
            emitMessage(msg)
        }
    }

    fun toggleDarkTheme(enabled: Boolean) {
        _darkTheme.value = enabled
    }

    fun generateHostapdPreview(): String {
        return HostapdConfigGenerator.generateHostapdConf(_draftConfig.value)
    }

    fun generateDnsmasqPreview(): String {
        return HostapdConfigGenerator.generateDnsmasqConf(_draftConfig.value)
    }

    fun exportLogs(context: Context, format: String) {
        viewModelScope.launch {
            val payload = if (format == "CSV") repository.exportLogsAsCsv() else repository.exportLogsAsJson()
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = if (format == "CSV") "text/csv" else "application/json"
                putExtra(Intent.EXTRA_SUBJECT, "WiFish Security Audit Export ($format)")
                putExtra(Intent.EXTRA_TEXT, payload)
            }
            context.startActivity(Intent.createChooser(sendIntent, "Export WiFish Logs ($format)"))
        }
    }

    private fun emitMessage(msg: String) {
        _userMessages.tryEmit(msg)
    }
}
