package com.wifish.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wifish.app.BuildConfig
import com.wifish.app.model.DetectionCapabilities
import com.wifish.app.model.DeviceCapabilities
import com.wifish.app.engine.RootEnvironmentInfo
import com.wifish.app.ui.components.SectionCard
import com.wifish.app.ui.components.StatusBadge
import com.wifish.app.ui.theme.crimsonAccent
import com.wifish.app.ui.theme.emeraldAccent

@Composable
fun SettingsScreen(
    capabilities: DeviceCapabilities,
    detection: DetectionCapabilities,
    rootEnvInfo: RootEnvironmentInfo?,
    darkTheme: Boolean,
    wrongPasswordCount: Int,
    onToggleDarkTheme: (Boolean) -> Unit,
    onTestRoot: () -> Unit,
    onSimulateWrongPassword: () -> Unit,
    onSimulateConnectedClient: () -> Unit,
    onExportLogs: (String) -> Unit,
    onClearAllLogs: () -> Unit,
    onClearAllClients: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onOpenShizukuApp: () -> Unit
) {
    var showClearDialog by remember { mutableStateOf(false) }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear All Captured Data?") },
            text = { Text("This permanently removes all captured clients, connection attempts, wrong password logs, and system events from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    showClearDialog = false
                    onClearAllLogs()
                    onClearAllClients()
                }) { Text("Clear Everything", color = MaterialTheme.colorScheme.crimsonAccent) }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Device & Environment Capabilities
        item {
            SectionCard(
                title = "Device & Wi-Fi Capabilities",
                subtitle = "Hardware and OS support detected on this phone",
                trailing = {
                    StatusBadge(
                        text = if (capabilities.isRootAvailable) "ROOTED" else "STANDARD",
                        color = if (capabilities.isRootAvailable) MaterialTheme.colorScheme.emeraldAccent else MaterialTheme.colorScheme.primary
                    )
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoLine("Device", capabilities.deviceModel)
                    InfoLine("Android API Level", "API ${capabilities.androidSdkInt}")
                    InfoLine("LocalOnlyHotspot API", if (capabilities.localOnlyHotspotSupported) "Supported (API 26+)" else "Not supported")
                    InfoLine("2.4 GHz SoftAP", if (capabilities.wifi24Supported) "Supported" else "Unavailable")
                    InfoLine("5 GHz Band", if (capabilities.wifi5Supported) "Supported" else "Not reported")
                    InfoLine("6 GHz Band (Wi-Fi 6E)", if (capabilities.wifi6Supported) "Supported" else "Not reported")
                    InfoLine("WPA3-Personal (SAE)", if (capabilities.wpa3SaeSupported) "Supported" else "Not reported")
                    if (capabilities.detectedInterfaces.isNotEmpty()) {
                        InfoLine("Network Interfaces", capabilities.detectedInterfaces.joinToString(", "))
                    }
                    if (rootEnvInfo != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                        InfoLine("Root Access (su)", if (rootEnvInfo!!.isRootAvailable) "Granted (${rootEnvInfo!!.suPath})" else "Not available")
                        InfoLine("hostapd Binary", rootEnvInfo!!.hostapdPath ?: "Not found")
                        InfoLine("dnsmasq Binary", rootEnvInfo!!.dnsmasqPath ?: "Not found")
                        InfoLine("iptables Binary", rootEnvInfo!!.iptablesPath ?: "Not found")
                        InfoLine("Wi-Fi Interfaces", rootEnvInfo!!.wirelessInterfaces.joinToString(", ").ifBlank { "None detected" })
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = onTestRoot,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Check Root & Tools")
                        }
                        OutlinedButton(
                            onClick = onOpenSystemSettings,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Wi-Fi Settings")
                        }
                    }
                }
            }
        }

        // Live Detection Capability Probe
        item {
            SectionCard(
                title = "Detection Sources (Live Probe)",
                subtitle = "What this device/ROM actually lets WiFish observe",
                trailing = {
                    StatusBadge(
                        text = if (detection.softApCallbackRegistered || detection.systemLogcatReadable || detection.rootAvailable || detection.shizukuAuthorized || detection.lanAnnouncementListening) "TRACKING" else "LIMITED",
                        color = if (detection.softApCallbackRegistered || detection.systemLogcatReadable || detection.rootAvailable || detection.shizukuAuthorized || detection.lanAnnouncementListening) MaterialTheme.colorScheme.emeraldAccent else MaterialTheme.colorScheme.primary
                    )
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoLine(
                        "SoftApCallback",
                        if (detection.softApCallbackRegistered) "Registered (real-time associations)" else "Not registered"
                    )
                    InfoLine("SoftAp Detail", detection.softApCallbackDetail)
                    InfoLine(
                        "System Logcat",
                        if (detection.systemLogcatReadable) "Readable (auth failures visible)" else "Not readable (non-root apps are sandboxed)"
                    )
                    InfoLine("AP Interface", detection.apInterfaceDetected.ifBlank { "None detected (start hotspot)" })
                    InfoLine("AP Subnet", detection.apSubnetDetected.ifBlank { "Unknown" })
                    InfoLine("ARP Entries Visible", detection.arpEntriesVisible.toString())
                    InfoLine("Shell Backend", detection.shellBackendLabel)
                    InfoLine(
                        "LAN Announcements (mDNS/SSDP)",
                        if (detection.lanAnnouncementListening) "Listening on AP subnet" else "Not listening (start the hotspot)"
                    )
                    InfoLine("Shizuku", detection.shizukuDetail.ifBlank { "Not probed yet" })
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRequestShizukuPermission,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Grant Shizuku")
                        }
                        OutlinedButton(
                            onClick = onOpenShizukuApp,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Open Shizuku App")
                        }
                    }
                    detection.notes.forEach { note ->
                        Text(
                            text = "• $note",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "How capture works: correct-password joins are recorded via SoftApCallback + ARP sweep + DHCP. Every failed authentication attempt is recorded with MAC + reason code when a privileged log source is available (root hostapd logs, or Shizuku shell-user logcat - tap Grant Shizuku above); the entered WPA passphrase is never transmitted (only a handshake MIC), so WPA plaintext is cryptographically unavailable to any app. Plaintext passwords ARE captured on OPEN networks with the portal Password Gate ON (try the 'Password-Capture Honeypot' profile). Correct joins are recorded via SoftApCallback + ARP sweep + DHCP + LAN announcements.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Appearance & Preferences
        item {
            SectionCard(title = "Preferences") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Dark Cyber-Network Theme", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Optimized for low-glare monitoring and security operations",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = darkTheme, onCheckedChange = onToggleDarkTheme)
                }
            }
        }

        // Lab Simulator & Diagnostics
        item {
            SectionCard(
                title = "Verification & Lab Simulator",
                subtitle = "Verify wrong-password capture and intruder alerts without a second phone"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onSimulateWrongPassword,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.crimsonAccent)
                    ) {
                        Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Simulate Wrong Password Attempt")
                    }
                    OutlinedButton(
                        onClick = onSimulateConnectedClient,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Simulate Authorized Connected Client")
                    }
                }
            }
        }

        // Data Management & Export
        item {
            SectionCard(
                title = "Audit Export & Storage",
                subtitle = "$wrongPasswordCount wrong-password record(s) stored locally"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { onExportLogs("JSON") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Export JSON")
                        }
                        OutlinedButton(
                            onClick = { onExportLogs("CSV") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Export CSV")
                        }
                    }
                    Button(
                        onClick = { showClearDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.crimsonAccent.copy(alpha = 0.16f), contentColor = MaterialTheme.colorScheme.crimsonAccent)
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clear All Local Data")
                    }
                }
            }
        }

        // About & Release Info
        item {
            SectionCard(
                title = "About WiFish",
                subtitle = "Advanced Wi-Fi Hotspot Manager"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InfoLine("App Version", "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
                    InfoLine("Package", BuildConfig.APPLICATION_ID)
                    InfoLine("Distribution", "Built via GitHub Actions → GitHub Releases (.apk)")
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Designed strictly for administering and auditing Wi-Fi hotspots you own and manage. All captured client details and logs remain stored locally on your device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(145.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}
