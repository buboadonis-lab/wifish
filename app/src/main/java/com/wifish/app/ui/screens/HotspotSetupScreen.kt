package com.wifish.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.wifish.app.model.HotspotConfig
import com.wifish.app.model.HotspotProfile
import com.wifish.app.model.MacFilterMode
import com.wifish.app.model.ProvisioningMode
import com.wifish.app.model.SecurityMode
import com.wifish.app.model.WifiBand
import com.wifish.app.model.WifiStandard
import com.wifish.app.ui.components.SectionCard
import com.wifish.app.ui.components.StatusBadge
import com.wifish.app.ui.theme.amberAccent
import com.wifish.app.ui.theme.crimsonAccent
import com.wifish.app.ui.theme.emeraldAccent
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HotspotSetupScreen(
    config: HotspotConfig,
    profiles: List<HotspotProfile>,
    validationErrors: List<String>,
    onUpdateConfig: ((HotspotConfig) -> HotspotConfig) -> Unit,
    onLoadProfile: (Long) -> Unit,
    onSaveProfile: (asNew: Boolean) -> Unit,
    onDeleteProfile: (Long) -> Unit,
    onGeneratePassword: () -> Unit,
    onApplyGatewayAutoDhcp: (String, Int) -> Unit,
    onStartHotspot: () -> Unit,
    onNavigateRules: () -> Unit,
    hostapdPreview: String,
    dnsmasqPreview: String
) {
    var showPassword by remember { mutableStateOf(false) }
    var expandedIdentity by remember { mutableStateOf(true) }
    var expandedRadio by remember { mutableStateOf(false) }
    var expandedNetwork by remember { mutableStateOf(false) }
    var expandedAccess by remember { mutableStateOf(false) }
    var expandedMonitoring by remember { mutableStateOf(true) }
    var expandedPreview by remember { mutableStateOf(false) }
    var previewTab by remember { mutableStateOf(0) } // 0=hostapd, 1=dnsmasq

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Saved Profiles Strip
        item {
            SectionCard(
                title = "Saved Network Profiles",
                subtitle = "Tap a preset to load, or save your custom configuration"
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    profiles.forEach { profile ->
                        FilterChip(
                            selected = profile.id == config.profileId,
                            onClick = { onLoadProfile(profile.id) },
                            label = { Text(profile.name) },
                            leadingIcon = {
                                Icon(Icons.Rounded.Bookmark, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onSaveProfile(false) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save")
                    }
                    OutlinedButton(
                        onClick = { onSaveProfile(true) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Bookmark, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save as New")
                    }
                    if (profiles.size > 1 && config.profileId > 0) {
                        IconButton(onClick = { onDeleteProfile(config.profileId) }) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = "Delete profile",
                                tint = MaterialTheme.colorScheme.crimsonAccent
                            )
                        }
                    }
                }
            }
        }

        // Validation banner if errors exist
        if (validationErrors.isNotEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.crimsonAccent.copy(alpha = 0.14f)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.crimsonAccent.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Configuration Needs Attention",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.crimsonAccent
                        )
                        validationErrors.forEach { err ->
                            Text("• $err", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }

        // 1. Network Identity & Security
        item {
            CollapsibleSection(
                title = "1. Network Identity & Security",
                subtitle = "SSID, passphrase, WPA2 / WPA3 / OWE / Open, hidden broadcast",
                expanded = expandedIdentity,
                onToggle = { expandedIdentity = !expandedIdentity }
            ) {
                OutlinedTextField(
                    value = config.profileName,
                    onValueChange = { v -> onUpdateConfig { it.copy(profileName = v) } },
                    label = { Text("Profile Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = config.ssid,
                    onValueChange = { v -> onUpdateConfig { it.copy(ssid = v) } },
                    label = { Text("Wi-Fi SSID (Network Name)") },
                    supportingText = { Text("${config.ssid.toByteArray(Charsets.UTF_8).size}/32 UTF-8 bytes") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Text("Security Mode", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SecurityMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.securityMode == mode,
                            onClick = { onUpdateConfig { it.copy(securityMode = mode) } },
                            label = { Text(mode.label) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = config.password,
                    onValueChange = { v -> onUpdateConfig { it.copy(password = v) } },
                    label = {
                        Text(
                            if (config.securityMode.requiresPassword) "Wi-Fi Passphrase (8–63 ASCII chars)"
                            else "Verification Password (for Captive Portal Gate)"
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Show/Hide Password"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onGeneratePassword,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Generate Strong Password")
                }
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    title = "Hidden SSID (Stealth Network)",
                    subtitle = "Do not broadcast SSID in beacon frames (root hostapd / supported ROMs)",
                    checked = config.hiddenSsid,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(hiddenSsid = v) } }
                )
            }
        }

        // 2. Radio, Band & Channel
        item {
            CollapsibleSection(
                title = "2. Radio, Band & Channel",
                subtitle = "${config.band.label} · Ch ${if (config.channel == 0) "Auto" else config.channel} · ${config.countryCode} · Beacon ${config.beaconInterval}",
                expanded = expandedRadio,
                onToggle = { expandedRadio = !expandedRadio }
            ) {
                Text("Frequency Band", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WifiBand.entries.forEach { band ->
                        FilterChip(
                            selected = config.band == band,
                            onClick = {
                                val defaultCh = if (band.supportedChannels.contains(config.channel)) config.channel else band.supportedChannels.first()
                                onUpdateConfig { it.copy(band = band, channel = defaultCh) }
                            },
                            label = { Text(band.label) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Wi-Fi Channel", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    config.band.supportedChannels.take(18).forEach { ch ->
                        FilterChip(
                            selected = config.channel == ch,
                            onClick = { onUpdateConfig { it.copy(channel = ch) } },
                            label = { Text(if (ch == 0) "Auto" else "Ch $ch") }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Wi-Fi Standard (IEEE 802.11)", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WifiStandard.entries.forEach { std ->
                        FilterChip(
                            selected = config.wifiStandard == std,
                            onClick = { onUpdateConfig { it.copy(wifiStandard = std) } },
                            label = { Text(std.label) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = config.countryCode,
                        onValueChange = { v ->
                            if (v.length <= 2) onUpdateConfig { it.copy(countryCode = v.uppercase()) }
                        },
                        label = { Text("Country (ISO)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = config.beaconInterval.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { n -> onUpdateConfig { it.copy(beaconInterval = n) } }
                        },
                        label = { Text("Beacon (TU)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text("Channel Width: ${config.channelWidthMhz} MHz", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(20, 40, 80).forEach { widthMhz ->
                        FilterChip(
                            selected = config.channelWidthMhz == widthMhz,
                            onClick = { onUpdateConfig { it.copy(channelWidthMhz = widthMhz) } },
                            label = { Text("$widthMhz MHz") }
                        )
                    }
                }
            }
        }

        // 3. IP, Subnet & DHCP
        item {
            CollapsibleSection(
                title = "3. IP, Subnet & DHCP",
                subtitle = "Gateway ${config.gatewayIp}/${config.subnetPrefix} · DHCP ${config.dhcpStartIp}–${config.dhcpEndIp}",
                expanded = expandedNetwork,
                onToggle = { expandedNetwork = !expandedNetwork }
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = config.gatewayIp,
                        onValueChange = { v -> onUpdateConfig { it.copy(gatewayIp = v) } },
                        label = { Text("Gateway IP") },
                        singleLine = true,
                        modifier = Modifier.weight(2f)
                    )
                    OutlinedTextField(
                        value = config.subnetPrefix.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { p ->
                                if (p in 8..30) onApplyGatewayAutoDhcp(config.gatewayIp, p)
                            }
                        },
                        label = { Text("CIDR /") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(6.dp))
                AssistChip(
                    onClick = { onApplyGatewayAutoDhcp(config.gatewayIp, config.subnetPrefix) },
                    label = { Text("Auto-fill DHCP Range (Mask ${config.subnetMask})") }
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = config.dhcpStartIp,
                        onValueChange = { v -> onUpdateConfig { it.copy(dhcpStartIp = v) } },
                        label = { Text("DHCP Start IP") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = config.dhcpEndIp,
                        onValueChange = { v -> onUpdateConfig { it.copy(dhcpEndIp = v) } },
                        label = { Text("DHCP End IP") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text("DHCP Lease Time", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("30m", "1h", "2h", "12h", "24h").forEach { lease ->
                        FilterChip(
                            selected = config.dhcpLeaseTime == lease,
                            onClick = { onUpdateConfig { it.copy(dhcpLeaseTime = lease) } },
                            label = { Text(lease) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = config.primaryDns,
                        onValueChange = { v -> onUpdateConfig { it.copy(primaryDns = v) } },
                        label = { Text("Primary DNS") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = config.secondaryDns,
                        onValueChange = { v -> onUpdateConfig { it.copy(secondaryDns = v) } },
                        label = { Text("Secondary DNS") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = "Share Upstream Internet (NAT)",
                    subtitle = "Forward mobile/Wi-Fi data to connected hotspot clients (root iptables)",
                    checked = config.shareUpstreamInternet,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(shareUpstreamInternet = v) } }
                )
                ToggleRow(
                    title = "Client Isolation (ap_isolate)",
                    subtitle = "Prevent connected devices from talking to each other (root hostapd)",
                    checked = config.clientIsolation,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(clientIsolation = v) } }
                )
            }
        }

        // 4. Access Control & Limits
        item {
            CollapsibleSection(
                title = "4. Access Control & Limits",
                subtitle = "Max ${config.maxClients} clients · MAC Filter: ${config.macFilterMode.label}",
                expanded = expandedAccess,
                onToggle = { expandedAccess = !expandedAccess }
            ) {
                Text("Max Connected Clients: ${config.maxClients}", style = MaterialTheme.typography.titleSmall)
                Slider(
                    value = config.maxClients.toFloat(),
                    onValueChange = { v -> onUpdateConfig { it.copy(maxClients = v.roundToInt().coerceIn(1, 64)) } },
                    valueRange = 1f..64f
                )
                Spacer(Modifier.height(8.dp))
                Text("MAC Address Filtering Policy", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MacFilterMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.macFilterMode == mode,
                            onClick = { onUpdateConfig { it.copy(macFilterMode = mode) } },
                            label = { Text(mode.label) }
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = onNavigateRules, shape = RoundedCornerShape(10.dp)) {
                    Text("Manage MAC Allowlist & Blocklist Rules →")
                }
                Spacer(Modifier.height(10.dp))
                Text("Auto-Shutdown Timer", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "Never", 15 to "15m", 30 to "30m", 60 to "1h", 120 to "2h").forEach { (mins, lbl) ->
                        FilterChip(
                            selected = config.autoStopMinutes == mins,
                            onClick = { onUpdateConfig { it.copy(autoStopMinutes = mins) } },
                            label = { Text(lbl) }
                        )
                    }
                }
            }
        }

        // 5. Monitoring & Wrong-Password Tracking
        item {
            CollapsibleSection(
                title = "5. Monitoring & Wrong-Password Tracking",
                subtitle = "Provisioning: ${config.provisioningMode.name} · Password Capture: ${if (config.captureWrongPasswords) "ON" else "OFF"}",
                expanded = expandedMonitoring,
                onToggle = { expandedMonitoring = !expandedMonitoring }
            ) {
                Text("Provisioning Engine", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProvisioningMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.provisioningMode == mode,
                            onClick = { onUpdateConfig { it.copy(provisioningMode = mode) } },
                            label = {
                                Column {
                                    Text(mode.label, fontWeight = FontWeight.SemiBold)
                                    Text(mode.description, style = MaterialTheme.typography.bodySmall)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    title = "Track & Display Incorrect Passwords",
                    subtitle = "Logs wrong passwords from Captive Portal (plaintext) & hostapd handshake failures",
                    checked = config.captureWrongPasswords,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(captureWrongPasswords = v) } }
                )
                ToggleRow(
                    title = "Enable Captive Portal Server",
                    subtitle = "Runs on-device HTTP + DNS captive portal capturing client IP, MAC, OS & User-Agent",
                    checked = config.captivePortalEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(captivePortalEnabled = v) } }
                )
                if (config.captivePortalEnabled) {
                    Spacer(Modifier.height(6.dp))
                    ToggleRow(
                        title = "Captive Portal Password Gate",
                        subtitle = "Visitors must enter your configured Wi-Fi password on the portal; every incorrect password is captured in plaintext and displayed live!",
                        checked = config.captivePortalPasswordGate,
                        onCheckedChange = { v -> onUpdateConfig { it.copy(captivePortalPasswordGate = v) } }
                    )
                    if (config.captivePortalPasswordGate && config.securityMode.requiresPassword) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Note: on a ${config.securityMode.label} network the Wi-Fi password is entered BEFORE joining, so a wrong password never reaches this portal and no plaintext is captured there. For plaintext portal capture use an OPEN network with the gate ON (see the 'Password-Capture Honeypot' profile). On WPA networks use Root hostapd mode to log handshake failures; correct associations are recorded automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = config.captivePortalTitle,
                        onValueChange = { v -> onUpdateConfig { it.copy(captivePortalTitle = v) } },
                        label = { Text("Captive Portal Page Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = config.captivePortalPort.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { p -> onUpdateConfig { it.copy(captivePortalPort = p) } }
                        },
                        label = { Text("Captive Portal HTTP Port") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text("Auto-Block After Wrong Password Attempts", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "Off", 1 to "1", 3 to "3", 5 to "5", 10 to "10").forEach { (count, lbl) ->
                        FilterChip(
                            selected = config.autoBlockThreshold == count,
                            onClick = { onUpdateConfig { it.copy(autoBlockThreshold = count) } },
                            label = { Text(lbl) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = "Notify on Wrong Password",
                    subtitle = "Post instant high-priority alert notification when wrong password is attempted",
                    checked = config.notifyOnWrongPassword,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(notifyOnWrongPassword = v) } }
                )
                ToggleRow(
                    title = "Notify on New Client",
                    subtitle = "Alert when a new device joins or probes your hotspot",
                    checked = config.notifyOnNewClient,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(notifyOnNewClient = v) } }
                )
                ToggleRow(
                    title = "Log 802.11 Probe Requests",
                    subtitle = "Capture probe requests seen by hostapd / logcat",
                    checked = config.logProbeRequests,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(logProbeRequests = v) } }
                )
            }
        }

        // 6. Live Generated Config Preview
        item {
            CollapsibleSection(
                title = "6. Generated Configuration Preview",
                subtitle = "Inspect generated hostapd.conf & dnsmasq.conf (used in Root mode)",
                expanded = expandedPreview,
                onToggle = { expandedPreview = !expandedPreview }
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = previewTab == 0,
                        onClick = { previewTab = 0 },
                        label = { Text("hostapd.conf") }
                    )
                    FilterChip(
                        selected = previewTab == 1,
                        onClick = { previewTab = 1 },
                        label = { Text("dnsmasq.conf") }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (previewTab == 0) hostapdPreview else dnsmasqPreview,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        // Action Bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onSaveProfile(false) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Config")
                }
                Button(
                    onClick = onStartHotspot,
                    enabled = validationErrors.isEmpty(),
                    modifier = Modifier.weight(1.3f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Apply & Start", fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun CollapsibleSection(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onToggle) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand"
                    )
                }
            }
            if (expanded) {
                Spacer(Modifier.height(12.dp))
                content()
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
