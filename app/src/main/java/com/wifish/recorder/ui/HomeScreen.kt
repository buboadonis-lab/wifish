package com.wifish.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wifish.recorder.engine.HotspotStatus
import com.wifish.recorder.engine.PortalDiagnostics

@Composable
fun HomeScreen(
    status: HotspotStatus,
    ssid: String,
    onSsidChange: (String) -> Unit,
    portalUrl: String,
    captureCount: Int,
    onToggle: () -> Unit,
    onOpenCaptured: () -> Unit,
    onOpenCustomize: () -> Unit,
    diagnostics: PortalDiagnostics,
    onEnableRootRedirect: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val running = status.running
    val starting = status.starting

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "WiFish Recorder",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "OPEN hotspot + fake captive portal. Every password typed on the portal page is captured instantly.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // ---------------------------------------------------------- status card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when {
                        starting -> CircularProgressIndicator(Modifier.size(28.dp))
                        running -> Icon(
                            Icons.Rounded.Wifi,
                            contentDescription = null,
                            tint = Color(0xFF34D399),
                            modifier = Modifier.size(30.dp)
                        )
                        status.errorMessage != null -> Icon(
                            Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(30.dp)
                        )
                        else -> Icon(
                            Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = when {
                                starting -> "Starting hotspot…"
                                running -> "Recorder is LIVE"
                                status.errorMessage != null -> "Couldn't start"
                                else -> "Recorder is stopped"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when {
                                running && status.isOpenNetwork ->
                                    "OPEN network “${status.ssid}” — anyone can join, the portal captures passwords."
                                running && !status.isOpenNetwork ->
                                    "Password network “${status.ssid}” (this ROM refused OPEN) — portal still captures after joining."
                                starting -> "Setting up the OPEN network…"
                                status.errorMessage != null -> status.errorMessage
                                else -> "Tap Start to open your fake Wi-Fi network."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (status.errorMessage != null && !running) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }

                if (running && !status.isOpenNetwork && status.wifiPassword.isNotBlank()) {
                    Text(
                        text = "Wi-Fi password (forced by ROM): ${status.wifiPassword}",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.Bold
                    )
                }

                if (running) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Portal port ${diagnostics.httpPort} · DNS trap " +
                            when {
                                diagnostics.dnsDirect -> "ON (UDP 53)"
                                diagnostics.rootRedirectActive -> "ON (root redirect)"
                                else -> "OFF"
                            } +
                            " · answers as ${diagnostics.answerIp.ifBlank { "?" }}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = if (diagnostics.dnsActive) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                    if (!diagnostics.dnsActive) {
                        Text(
                            text = "DNS trap is OFF - phones won't auto-open the page. ${diagnostics.dnsDetail.ifBlank { "Android blocks normal apps from port 53." }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        if (diagnostics.rootDetail.isNotBlank()) {
                            Text(
                                text = diagnostics.rootDetail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    if (diagnostics.httpPort != 80 && !diagnostics.port80Active && !diagnostics.rootRedirectActive) {
                        Text(
                            text = "Port 80 unavailable on this device - the automatic sign-in pop-up may not trigger. ${diagnostics.port80Detail} The address above still works when opened manually.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                if (running && !diagnostics.rootRedirectActive) {
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = onEnableRootRedirect,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Enable automatic pop-up (root)")
                    }
                    Text(
                        text = "Rooted phone? Tap this, then tap Allow in the Magisk/KernelSU prompt. The app routes guest ports 53/80 into the portal with root rules (removed when you stop).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (running && portalUrl.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Portal page",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = portalUrl,
                                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString(portalUrl))
                        }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy portal address")
                        }
                    }
                    Text(
                        text = if (diagnostics.dnsActive) {
                            "Phones should show this page automatically after joining (captive-portal detection). If one doesn't, have them open any website in their browser - it lands here - or open the address above directly."
                        } else {
                            "Automatic pop-up needs direct UDP 53 access or root (see DNS trap status above). On a guest phone, open this exact address in its browser: $portalUrl"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // ---------------------------------------------------------- settings + actions
        OutlinedTextField(
            value = ssid,
            onValueChange = onSsidChange,
            label = { Text("Network name (SSID)") },
            supportingText = { Text("The OPEN network name everyone nearby will see") },
            singleLine = true,
            enabled = !running && !starting,
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            onClick = onToggle,
            enabled = !starting,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (running) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                contentColor = if (running) Color.White else MaterialTheme.colorScheme.onPrimary
            )
        ) {
            Icon(
                imageVector = if (running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    starting -> "Starting…"
                    running -> "Stop Hotspot & Recorder"
                    else -> "Start OPEN Hotspot"
                },
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium
            )
        }

        if (captureCount > 0) {
            OutlinedButton(
                onClick = onOpenCaptured,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("View captured passwords ($captureCount)")
            }
        }

        OutlinedButton(
            onClick = onOpenCustomize,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text("Customize the fake login page")
        }

        // ---------------------------------------------------------- how it works
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("How the trap works", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "1. The OPEN hotspot lures people in — no password needed to join.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "2. Captive-portal detection does the rest: phones probe connectivitycheck.../generate_204, get our page instead of the internet, and auto-open the sign-in browser - no address needed. (Customize the page in the Customize tab.)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "3. The moment they type a password and tap Connect, it appears in the Captured tab — right or wrong.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
