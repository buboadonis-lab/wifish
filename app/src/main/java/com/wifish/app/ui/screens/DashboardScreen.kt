package com.wifish.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wifish.app.engine.QrCodeGenerator
import com.wifish.app.model.AttemptType
import com.wifish.app.model.HotspotConfig
import com.wifish.app.model.HotspotEvent
import com.wifish.app.model.HotspotRunState
import com.wifish.app.model.LiveHotspotState
import com.wifish.app.ui.components.CopyableFieldRow
import com.wifish.app.ui.components.EmptyStateCard
import com.wifish.app.ui.components.SectionCard
import com.wifish.app.ui.components.StatusBadge
import com.wifish.app.ui.components.WifiQrCodeView
import com.wifish.app.ui.components.copyToClipboard
import com.wifish.app.ui.components.formatShortTime
import com.wifish.app.ui.components.formatUptime
import com.wifish.app.ui.theme.CyberBlue
import com.wifish.app.ui.theme.CyberCyan
import com.wifish.app.ui.theme.CyberSurface
import com.wifish.app.ui.theme.amberAccent
import com.wifish.app.ui.theme.crimsonAccent
import com.wifish.app.ui.theme.emeraldAccent
import com.wifish.app.ui.theme.purpleAccent
import kotlinx.coroutines.delay

@Composable
fun DashboardScreen(
    liveState: LiveHotspotState,
    config: HotspotConfig,
    recentEvents: List<HotspotEvent>,
    isBusy: Boolean,
    isRootAvailable: Boolean,
    onToggleHotspot: () -> Unit,
    onRestartHotspot: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onNavigateSetup: () -> Unit,
    onNavigateClients: () -> Unit,
    onNavigateWrongPasswords: () -> Unit,
    onNavigateAttempts: () -> Unit,
    onNavigateRules: () -> Unit,
    onSimulateWrongPassword: () -> Unit,
    onSimulateConnectedClient: () -> Unit,
    onTogglePasswordRecorder: () -> Unit
) {
    val context = LocalContext.current
    var showPassword by remember { mutableStateOf(false) }
    var showQrDialog by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(liveState.runState) {
        while (liveState.runState == HotspotRunState.RUNNING) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val isRunning = liveState.runState == HotspotRunState.RUNNING
    val isStarting = liveState.runState == HotspotRunState.STARTING

    val displaySsid = if (isRunning && liveState.activeSsid.isNotBlank()) liveState.activeSsid else config.ssid
    val displayPassword = if (isRunning && liveState.activePassword.isNotBlank()) liveState.activePassword else config.password
    val displaySecurity = if (isRunning && liveState.activeSecurityLabel.isNotBlank()) liveState.activeSecurityLabel else config.securityMode.label
    val isRecorderRunning = isRunning &&
        liveState.captivePortalUrl.isNotBlank() &&
        displaySecurity.startsWith("Open", ignoreCase = true)

    if (showQrDialog) {
        val qrPayload = QrCodeGenerator.buildWifiQrPayload(
            ssid = displaySsid,
            password = displayPassword,
            securityLabel = displaySecurity,
            hiddenSsid = config.hiddenSsid
        )
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = { Text("Share Wi-Fi Network", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    WifiQrCodeView(payload = qrPayload)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = displaySsid,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (config.securityMode.requiresPassword || displayPassword.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Password: $displayPassword",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Scan with any phone camera to join $displaySsid directly.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showQrDialog = false }) { Text("Close") }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Hotspot Control Card
        item {
            val statusColor = when (liveState.runState) {
                HotspotRunState.RUNNING -> MaterialTheme.colorScheme.emeraldAccent
                HotspotRunState.STARTING -> MaterialTheme.colorScheme.amberAccent
                HotspotRunState.ERROR -> MaterialTheme.colorScheme.crimsonAccent
                HotspotRunState.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = androidx.compose.foundation.BorderStroke(
                    width = if (isRunning) 1.5.dp else 1.dp,
                    color = if (isRunning) statusColor.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    if (isRunning) statusColor.copy(alpha = 0.14f) else CyberBlue.copy(alpha = 0.12f),
                                    Color.Transparent
                                )
                            )
                        )
                        .padding(18.dp)
                ) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = CircleShape,
                                    color = statusColor.copy(alpha = 0.18f),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (isRunning) Icons.Rounded.WifiTethering else Icons.Rounded.Wifi,
                                            contentDescription = null,
                                            tint = statusColor,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = displaySsid,
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (isRunning) "Uptime ${formatUptime(liveState.startedAtMs, nowMs)}" else "Ready to broadcast",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            StatusBadge(
                                text = liveState.runState.name,
                                color = statusColor
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatusBadge(
                                text = displaySecurity,
                                color = MaterialTheme.colorScheme.primary
                            )
                            StatusBadge(
                                text = config.band.label,
                                color = MaterialTheme.colorScheme.purpleAccent
                            )
                            if (config.hiddenSsid) {
                                StatusBadge(
                                    text = "Hidden SSID",
                                    color = MaterialTheme.colorScheme.amberAccent
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = liveState.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (liveState.lastError != null) MaterialTheme.colorScheme.crimsonAccent else MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (isRunning && liveState.monitorStatus.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Detection: ${liveState.monitorStatus}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Spacer(Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onToggleHotspot,
                                enabled = !isBusy && !isStarting,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isRunning) MaterialTheme.colorScheme.crimsonAccent else MaterialTheme.colorScheme.primary,
                                    contentColor = if (isRunning) Color.White else MaterialTheme.colorScheme.onPrimary
                                )
                            ) {
                                Icon(
                                    imageVector = if (isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (isRunning) "Stop Hotspot" else "Start Hotspot", fontWeight = FontWeight.Bold)
                            }

                            if (isRunning) {
                                OutlinedButton(
                                    onClick = onRestartHotspot,
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "Restart", modifier = Modifier.size(18.dp))
                                }
                            }

                            OutlinedButton(
                                onClick = { showQrDialog = true },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = "Wi-Fi QR Code", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // Password Recorder (Honeypot): one-tap OPEN network whose portal page
        // records every password clients type (right or wrong).
        item {
            SectionCard(
                title = "Password Recorder (Honeypot)",
                subtitle = "Record the passwords people type to get on your Wi-Fi"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Starts an OPEN Wi-Fi network (no Wi-Fi password needed to join). Anyone who connects gets a portal page and must type a password there - EVERY entry, right or wrong, is recorded in Intruders with device details.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isRecorderRunning) {
                        Text(
                            text = "RECORDING - portal: ${liveState.captivePortalUrl}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.emeraldAccent
                        )
                        Text(
                            text = "If a guest's phone does not show the portal automatically, have them open the address above in their browser.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onTogglePasswordRecorder,
                            enabled = !isBusy && !isStarting,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isRecorderRunning) MaterialTheme.colorScheme.crimsonAccent else MaterialTheme.colorScheme.emeraldAccent,
                                contentColor = if (isRecorderRunning) Color.White else Color.Black
                            )
                        ) {
                            Icon(
                                imageVector = if (isRecorderRunning) Icons.Rounded.Stop else Icons.Rounded.LockOpen,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (isRecorderRunning) "Stop Password Recorder" else "Start Password Recorder",
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (isRecorderRunning) {
                            OutlinedButton(
                                onClick = onNavigateWrongPasswords,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Watch Intruders")
                            }
                        }
                    }
                }
            }
        }

        // Live KPI Counters (4 cards)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    modifier = Modifier.weight(1f),
                    label = "Online",
                    value = liveState.connectedCount.toString(),
                    accent = MaterialTheme.colorScheme.emeraldAccent,
                    icon = Icons.Rounded.Devices,
                    onClick = onNavigateClients
                )
                MetricTile(
                    modifier = Modifier.weight(1f),
                    label = "Attempts",
                    value = liveState.attemptsCount.toString(),
                    accent = MaterialTheme.colorScheme.primary,
                    icon = Icons.Rounded.Wifi,
                    onClick = onNavigateAttempts
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    modifier = Modifier.weight(1f),
                    label = "Wrong Passwords",
                    value = liveState.wrongPasswordCount.toString(),
                    accent = MaterialTheme.colorScheme.crimsonAccent,
                    icon = Icons.Rounded.Warning,
                    highlight = liveState.wrongPasswordCount > 0,
                    onClick = onNavigateWrongPasswords
                )
                MetricTile(
                    modifier = Modifier.weight(1f),
                    label = "Blocked",
                    value = liveState.blockedCount.toString(),
                    accent = MaterialTheme.colorScheme.amberAccent,
                    icon = Icons.Rounded.Block,
                    onClick = onNavigateRules
                )
            }
        }

        // Active Credentials & Portal Access Card
        item {
            SectionCard(
                title = "Active Network & Portal",
                subtitle = if (isRootAvailable) "Root mode ready · Full hostapd control available" else "Standard Android mode · No root required",
                trailing = {
                    TextButton(onClick = onNavigateSetup) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Edit")
                    }
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CopyableFieldRow(
                        label = "Network SSID",
                        value = displaySsid,
                        onCopy = { copyToClipboard(context, "SSID", displaySsid) }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Password",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = when {
                                    displayPassword.isBlank() -> "Open (No Passphrase)"
                                    showPassword -> displayPassword
                                    else -> "•".repeat(displayPassword.length.coerceAtLeast(8))
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Toggle password visibility"
                            )
                        }
                        IconButton(onClick = { copyToClipboard(context, "Password", displayPassword) }) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = "Copy password",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    val portalDisplayUrl = liveState.captivePortalUrl.ifBlank {
                        if (config.captivePortalEnabled) "http://${liveState.gatewayIp.ifBlank { config.gatewayIp }}:${config.captivePortalPort}/ (start hotspot)" else "Disabled in Setup"
                    }
                    CopyableFieldRow(
                        label = "Captive Portal URL (${if (config.captivePortalPasswordGate) "Password Gate ON" else "Open Portal"})",
                        value = portalDisplayUrl,
                        valueColor = if (liveState.captivePortalUrl.isNotBlank()) MaterialTheme.colorScheme.emeraldAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        onCopy = { copyToClipboard(context, "Portal URL", portalDisplayUrl) }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenSystemSettings,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("System Hotspot", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onSimulateWrongPassword,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Test Intruder", maxLines = 1)
                        }
                    }
                }
            }
        }

        // Quick Test Simulator Strip
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Lab Verification Simulator", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Test wrong-password capture & client detection on this device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onSimulateConnectedClient) {
                        Text("+ Test Client")
                    }
                }
            }
        }

        // Live Recent Events Feed
        item {
            SectionCard(
                title = "Live Activity Feed",
                subtitle = "Real-time hotspot, client & security events",
                trailing = {
                    TextButton(onClick = onNavigateAttempts) { Text("View All") }
                }
            ) {
                if (recentEvents.isEmpty()) {
                    EmptyStateCard(
                        title = "No Activity Yet",
                        description = "Start your Wi-Fi hotspot or tap 'Test Intruder' to watch live connection attempts and wrong-password events appear here."
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        recentEvents.take(8).forEach { ev ->
                            val evColor = when (ev.severity) {
                                com.wifish.app.model.EventSeverity.ALERT -> MaterialTheme.colorScheme.crimsonAccent
                                com.wifish.app.model.EventSeverity.WARNING -> MaterialTheme.colorScheme.amberAccent
                                com.wifish.app.model.EventSeverity.INFO -> MaterialTheme.colorScheme.emeraldAccent
                                com.wifish.app.model.EventSeverity.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                    .padding(10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 5.dp)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(evColor)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = ev.tag,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = evColor,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = formatShortTime(ev.timestampMs),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = ev.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    accent: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier.clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(
            if (highlight) 1.5.dp else 1.dp,
            if (highlight) accent.copy(alpha = 0.8f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.15f),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleLarge,
                    color = if (highlight) accent else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
