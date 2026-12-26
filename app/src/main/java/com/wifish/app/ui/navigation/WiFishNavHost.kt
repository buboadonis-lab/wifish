package com.wifish.app.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wifish.app.model.HotspotRunState
import com.wifish.app.ui.WiFishViewModel
import com.wifish.app.ui.screens.ClientsScreen
import com.wifish.app.ui.screens.DashboardScreen
import com.wifish.app.ui.screens.HotspotSetupScreen
import com.wifish.app.ui.screens.IntrudersScreen
import com.wifish.app.ui.screens.LogsAndRulesScreen
import com.wifish.app.ui.screens.SettingsScreen
import com.wifish.app.ui.theme.crimsonAccent
import com.wifish.app.ui.theme.emeraldAccent
import kotlinx.coroutines.launch

private enum class WiFishTab(
    val title: String,
    val icon: ImageVector
) {
    DASHBOARD("Hotspot", Icons.Rounded.Wifi),
    SETUP("Setup", Icons.Rounded.Tune),
    CLIENTS("Clients", Icons.Rounded.Devices),
    INTRUDERS("Intruders", Icons.Rounded.Security),
    TOOLS("Tools", Icons.Rounded.AdminPanelSettings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WiFishAppShell(
    viewModel: WiFishViewModel,
    onRequestPermissions: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var currentTab by remember { mutableStateOf(WiFishTab.DASHBOARD) }
    var intrudersInitialTab by remember { mutableIntStateOf(0) }

    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val draftConfig by viewModel.draftConfig.collectAsStateWithLifecycle()
    val validationErrors by viewModel.validationErrors.collectAsStateWithLifecycle()
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val clients by viewModel.clients.collectAsStateWithLifecycle()
    val attempts by viewModel.attempts.collectAsStateWithLifecycle()
    val wrongPasswords by viewModel.wrongPasswords.collectAsStateWithLifecycle()
    val macRules by viewModel.macRules.collectAsStateWithLifecycle()
    val events by viewModel.events.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val detectionCapabilities by viewModel.detectionCapabilities.collectAsStateWithLifecycle()
    val rootEnvInfo by viewModel.rootEnvInfo.collectAsStateWithLifecycle()
    val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.userMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val isRunning = liveState.runState == HotspotRunState.RUNNING
    val onlineCount = clients.count { it.isOnline }
    val wrongCount = wrongPasswords.size

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    androidx.compose.foundation.layout.Column {
                        Text(
                            text = "WiFish",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when (currentTab) {
                                WiFishTab.DASHBOARD -> if (isRunning) "Active · ${liveState.activeSsid}" else "Advanced Wi-Fi Hotspot Manager"
                                WiFishTab.SETUP -> "Configure Wi-Fi Network Parameters"
                                WiFishTab.CLIENTS -> "Device Identification & Details"
                                WiFishTab.INTRUDERS -> "Wrong Passwords & Connection Attempts"
                                WiFishTab.TOOLS -> "MAC Rules, Audit Logs & Diagnostics"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (currentTab == WiFishTab.DASHBOARD && isRunning) MaterialTheme.colorScheme.emeraldAccent else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (!capabilities.isRootAvailable && capabilities.androidSdkInt >= 33) {
                        androidx.compose.material3.TextButton(onClick = onRequestPermissions) {
                            Text("Perms", style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        androidx.compose.material3.TextButton(onClick = { currentTab = WiFishTab.TOOLS }) {
                            Text("Info", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp
            ) {
                WiFishTab.entries.forEach { tab ->
                    val badgeCount = when (tab) {
                        WiFishTab.CLIENTS -> onlineCount
                        WiFishTab.INTRUDERS -> wrongCount
                        else -> 0
                    }
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = {
                            currentTab = tab
                            if (tab == WiFishTab.INTRUDERS) intrudersInitialTab = 0
                        },
                        icon = {
                            if (badgeCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge(
                                            containerColor = if (tab == WiFishTab.INTRUDERS) MaterialTheme.colorScheme.crimsonAccent else MaterialTheme.colorScheme.primary
                                        ) {
                                            Text(badgeCount.toString())
                                        }
                                    }
                                ) {
                                    Icon(tab.icon, contentDescription = tab.title)
                                }
                            } else {
                                Icon(tab.icon, contentDescription = tab.title)
                            }
                        },
                        label = { Text(tab.title) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        )
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (currentTab) {
                WiFishTab.DASHBOARD -> DashboardScreen(
                    liveState = liveState,
                    config = draftConfig,
                    recentEvents = events,
                    isBusy = isBusy,
                    isRootAvailable = capabilities.isRootAvailable,
                    onToggleHotspot = {
                        onRequestPermissions()
                        viewModel.toggleHotspot()
                    },
                    onRestartHotspot = { viewModel.restartHotspot() },
                    onOpenSystemSettings = { viewModel.openSystemHotspotSettings(context) },
                    onNavigateSetup = { currentTab = WiFishTab.SETUP },
                    onNavigateClients = { currentTab = WiFishTab.CLIENTS },
                    onNavigateWrongPasswords = {
                        intrudersInitialTab = 0
                        currentTab = WiFishTab.INTRUDERS
                    },
                    onNavigateAttempts = {
                        intrudersInitialTab = 1
                        currentTab = WiFishTab.INTRUDERS
                    },
                    onNavigateRules = { currentTab = WiFishTab.TOOLS },
                    onSimulateWrongPassword = { viewModel.runSimulatedWrongPassword() },
                    onSimulateConnectedClient = { viewModel.runSimulatedConnectedClient() },
                    onTogglePasswordRecorder = {
                        val recorderActive = liveState.runState == HotspotRunState.RUNNING &&
                            liveState.captivePortalUrl.isNotBlank() &&
                            liveState.activeSecurityLabel.startsWith("Open", ignoreCase = true)
                        if (recorderActive) {
                            viewModel.stopHotspot()
                        } else {
                            onRequestPermissions()
                            viewModel.startPasswordRecorder()
                        }
                    }
                )

                WiFishTab.SETUP -> HotspotSetupScreen(
                    config = draftConfig,
                    profiles = profiles,
                    validationErrors = validationErrors,
                    onUpdateConfig = viewModel::updateDraftConfig,
                    onLoadProfile = viewModel::loadProfile,
                    onSaveProfile = viewModel::saveDraftProfile,
                    onDeleteProfile = viewModel::deleteProfile,
                    onGeneratePassword = viewModel::generateStrongPassword,
                    onApplyGatewayAutoDhcp = viewModel::applyGatewayAndAutoDhcp,
                    onStartHotspot = {
                        onRequestPermissions()
                        viewModel.startHotspot()
                    },
                    onNavigateRules = { currentTab = WiFishTab.TOOLS },
                    hostapdPreview = viewModel.generateHostapdPreview(),
                    dnsmasqPreview = viewModel.generateDnsmasqPreview()
                )

                WiFishTab.CLIENTS -> ClientsScreen(
                    clients = clients,
                    onSetBlocked = viewModel::setClientBlocked,
                    onAuthorizeClient = viewModel::authorizeClient,
                    onUpdateLabel = viewModel::updateClientLabel,
                    onDisconnectClient = viewModel::disconnectClient,
                    onDeleteClient = viewModel::deleteClient,
                    onClearAllClients = viewModel::clearAllClients
                )

                WiFishTab.INTRUDERS -> IntrudersScreen(
                    initialTab = intrudersInitialTab,
                    wrongPasswords = wrongPasswords,
                    attempts = attempts,
                    autoBlockThreshold = draftConfig.autoBlockThreshold,
                    onBlockMac = { mac -> viewModel.setClientBlocked(mac, true) },
                    onDeleteWrongPassword = viewModel::deleteWrongPasswordRecord,
                    onSimulateWrongPassword = viewModel::runSimulatedWrongPassword,
                    onClearAllLogs = viewModel::clearAllLogsAndAlerts
                )

                WiFishTab.TOOLS -> {
                    var toolsView by remember { mutableIntStateOf(0) } // 0=Rules/Logs, 1=Settings/Diagnostics
                    androidx.compose.foundation.layout.Column(modifier = Modifier) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            androidx.compose.material3.FilterChip(
                                selected = toolsView == 0,
                                onClick = { toolsView = 0 },
                                label = { Text("Rules & Logs") }
                            )
                            androidx.compose.material3.FilterChip(
                                selected = toolsView == 1,
                                onClick = { toolsView = 1 },
                                label = { Text("Diagnostics & Settings") }
                            )
                        }
                        if (toolsView == 0) {
                            LogsAndRulesScreen(
                                events = events,
                                macRules = macRules,
                                onAddMacRule = viewModel::addMacRule,
                                onDeleteMacRule = viewModel::deleteMacRule,
                                onClearEvents = {
                                    scope.launch {
                                        viewModel.clearAllLogsAndAlerts()
                                    }
                                },
                                onExportLogs = { fmt -> viewModel.exportLogs(context, fmt) }
                            )
                        } else {
                            SettingsScreen(
                                capabilities = capabilities,
                                detection = detectionCapabilities,
                                rootEnvInfo = rootEnvInfo,
                                darkTheme = darkTheme,
                                wrongPasswordCount = wrongCount,
                                onToggleDarkTheme = viewModel::toggleDarkTheme,
                                onTestRoot = viewModel::testRootAccess,
                                onSimulateWrongPassword = viewModel::runSimulatedWrongPassword,
                                onSimulateConnectedClient = viewModel::runSimulatedConnectedClient,
                                onExportLogs = { fmt -> viewModel.exportLogs(context, fmt) },
                                onClearAllLogs = viewModel::clearAllLogsAndAlerts,
                                onClearAllClients = viewModel::clearAllClients,
                                onOpenSystemSettings = { viewModel.openSystemHotspotSettings(context) },
                                onRequestShizukuPermission = viewModel::requestShizukuPermission,
                                onOpenShizukuApp = { viewModel.openShizukuApp(context) }
                            )
                        }
                    }
                }
            }
        }
    }
}
