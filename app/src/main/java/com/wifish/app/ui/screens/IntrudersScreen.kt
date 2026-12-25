package com.wifish.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wifish.app.model.AttemptType
import com.wifish.app.model.ConnectionAttempt
import com.wifish.app.model.EventSource
import com.wifish.app.model.WrongPasswordRecord
import com.wifish.app.ui.components.EmptyStateCard
import com.wifish.app.ui.components.StatusBadge
import com.wifish.app.ui.components.copyToClipboard
import com.wifish.app.ui.components.formatTimestamp
import com.wifish.app.ui.theme.amberAccent
import com.wifish.app.ui.theme.crimsonAccent
import com.wifish.app.ui.theme.emeraldAccent
import com.wifish.app.ui.theme.purpleAccent

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IntrudersScreen(
    initialTab: Int = 0,
    wrongPasswords: List<WrongPasswordRecord>,
    attempts: List<ConnectionAttempt>,
    autoBlockThreshold: Int,
    onBlockMac: (String) -> Unit,
    onDeleteWrongPassword: (Long) -> Unit,
    onSimulateWrongPassword: () -> Unit,
    onClearAllLogs: () -> Unit
) {
    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) } // 0=Wrong Passwords, 1=All Attempts
    var searchQuery by remember { mutableStateOf("") }
    var sourceFilter by remember { mutableStateOf("ALL") }
    val context = LocalContext.current

    val uniqueOffenders = remember(wrongPasswords) {
        wrongPasswords.map { it.macAddress.ifBlank { it.ipAddress } }.filter { it.isNotBlank() }.distinct().size
    }
    val autoBlockedCount = remember(wrongPasswords) {
        wrongPasswords.count { it.wasAutoBlocked }
    }

    val filteredWrong = remember(wrongPasswords, searchQuery, sourceFilter) {
        wrongPasswords.filter { r ->
            val matchSource = when (sourceFilter) {
                "PLAINTEXT" -> r.isPlaintextCaptured
                "HANDSHAKE" -> !r.isPlaintextCaptured
                "BLOCKED" -> r.wasAutoBlocked
                else -> true
            }
            val q = searchQuery.trim().lowercase()
            val matchQuery = q.isEmpty() ||
                r.enteredPassword.lowercase().contains(q) ||
                r.macAddress.lowercase().contains(q) ||
                r.ipAddress.lowercase().contains(q) ||
                r.vendor.lowercase().contains(q) ||
                r.hostname.lowercase().contains(q)
            matchSource && matchQuery
        }
    }

    val filteredAttempts = remember(attempts, searchQuery, sourceFilter) {
        attempts.filter { a ->
            val matchSource = when (sourceFilter) {
                "WRONG_PWD" -> a.attemptType == AttemptType.AUTH_FAILED_WRONG_PASSWORD
                "PROBES" -> a.attemptType == AttemptType.PROBE_REQUEST || a.attemptType == AttemptType.PROBE_SCAN_DETECTED
                "BLOCKED" -> a.attemptType == AttemptType.BLOCKED_BY_MAC_FILTER
                "DHCP" -> a.attemptType == AttemptType.DHCP_REQUEST
                else -> true
            }
            val q = searchQuery.trim().lowercase()
            val matchQuery = q.isEmpty() ||
                a.macAddress.lowercase().contains(q) ||
                a.ipAddress.lowercase().contains(q) ||
                a.hostname.lowercase().contains(q) ||
                a.vendor.lowercase().contains(q) ||
                a.detailSummary.lowercase().contains(q) ||
                a.reasonDescription.lowercase().contains(q)
            matchSource && matchQuery
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header & Summary Banner
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Intruders & Wrong Passwords", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Tracks incorrect passwords and connection attempts on your hotspot",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onSimulateWrongPassword) {
                    Text("+ Test")
                }
            }
        }

        // Summary Metrics Strip
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryPill(
                    modifier = Modifier.weight(1f),
                    label = "Wrong Passwords",
                    value = wrongPasswords.size.toString(),
                    color = MaterialTheme.colorScheme.crimsonAccent
                )
                SummaryPill(
                    modifier = Modifier.weight(1f),
                    label = "Unique Offenders",
                    value = uniqueOffenders.toString(),
                    color = MaterialTheme.colorScheme.amberAccent
                )
                SummaryPill(
                    modifier = Modifier.weight(1f),
                    label = "Auto-Blocked",
                    value = autoBlockedCount.toString(),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // Primary Tab Switcher
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TabSegmentButton(
                    modifier = Modifier.weight(1f),
                    selected = selectedTab == 0,
                    title = "Wrong Passwords (${wrongPasswords.size})",
                    activeColor = MaterialTheme.colorScheme.crimsonAccent,
                    onClick = {
                        selectedTab = 0
                        sourceFilter = "ALL"
                    }
                )
                TabSegmentButton(
                    modifier = Modifier.weight(1f),
                    selected = selectedTab == 1,
                    title = "All Attempts (${attempts.size})",
                    activeColor = MaterialTheme.colorScheme.primary,
                    onClick = {
                        selectedTab = 1
                        sourceFilter = "ALL"
                    }
                )
            }
        }

        // Search & Filter Chips
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(if (selectedTab == 0) "Search wrong password, MAC, IP, vendor..." else "Search MAC, IP, hostname, reason...")
                },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val chips = if (selectedTab == 0) {
                        listOf("ALL" to "All", "PLAINTEXT" to "Plaintext Portal", "HANDSHAKE" to "WPA Handshake", "BLOCKED" to "Auto-Blocked")
                    } else {
                        listOf("ALL" to "All", "WRONG_PWD" to "Wrong Pwd", "PROBES" to "Probes", "DHCP" to "DHCP", "BLOCKED" to "Blocked")
                    }
                    chips.forEach { (key, label) ->
                        FilterChip(
                            selected = sourceFilter == key,
                            onClick = { sourceFilter = key },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        // Content List
        if (selectedTab == 0) {
            if (filteredWrong.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "No Wrong Password Attempts Captured",
                        description = "Incorrect passwords appear here from two sources:\n\n1) Captive Portal (plaintext): on an OPEN network with the Password Gate ON, every wrong password entered on the portal page is shown exactly as typed. Note: on WPA2/WPA3 networks a wrong Wi-Fi password is entered BEFORE joining, so it never reaches the portal — use the 'Password-Capture Honeypot' (Open + Gate) profile for plaintext capture.\n\n2) WPA handshake failures (MAC + reason, no plaintext possible): requires Root hostapd mode or a readable system logcat — see Tools → Diagnostics & Settings for what this device exposes.\n\nTap '+ Test' to see how captured wrong passwords appear."
                    )
                }
            } else {
                items(filteredWrong, key = { it.id }) { record ->
                    WrongPasswordCard(
                        record = record,
                        onCopyPassword = { copyToClipboard(context, "Captured Wrong Password", record.enteredPassword) },
                        onBlockMac = { if (record.macAddress.isNotBlank()) onBlockMac(record.macAddress) },
                        onDelete = { onDeleteWrongPassword(record.id) }
                    )
                }
            }
        } else {
            if (filteredAttempts.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "No Connection Attempts Logged Yet",
                        description = "Every observed connection attempt will appear here: correct-password associations (SoftApCallback), ARP-subnet discoveries, DHCP leases, portal visits with correct/wrong passwords, blocked attempts, and disconnects.\n\nWhile the hotspot runs, the Dashboard 'Detection:' line shows which sources are active on this device. If it shows 'SoftApCallback OFF · logcat blocked', detection relies on the ARP sweep — clients appear once they associate and receive an IP."
                    )
                }
            } else {
                items(filteredAttempts, key = { it.id }) { attempt ->
                    ConnectionAttemptCard(
                        attempt = attempt,
                        onCopyDetails = {
                            val details = "${formatTimestamp(attempt.timestampMs)} | ${attempt.attemptType.label} | MAC=${attempt.macAddress} | IP=${attempt.ipAddress} | ${attempt.reasonDescription}"
                            copyToClipboard(context, "Connection Attempt", details)
                        }
                    )
                }
            }
        }

        if (wrongPasswords.isNotEmpty() || attempts.isNotEmpty()) {
            item {
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onClearAllLogs,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.crimsonAccent)
                    Spacer(Modifier.width(6.dp))
                    Text("Clear Captured Logs", color = MaterialTheme.colorScheme.crimsonAccent)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WrongPasswordCard(
    record: WrongPasswordRecord,
    onCopyPassword: () -> Unit,
    onBlockMac: () -> Unit,
    onDelete: () -> Unit
) {
    var revealed by remember(record.id) { mutableStateOf(record.isPlaintextCaptured) }
    val accent = if (record.isPlaintextCaptured) MaterialTheme.colorScheme.crimsonAccent else MaterialTheme.colorScheme.amberAccent

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.2.dp, accent.copy(alpha = 0.65f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = if (record.isPlaintextCaptured) Icons.Rounded.Key else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (record.isPlaintextCaptured) "Incorrect Password Captured" else "WPA Auth / PSK Failure",
                        style = MaterialTheme.typography.titleSmall,
                        color = accent
                    )
                }
                Text(
                    text = formatTimestamp(record.timestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Password Highlight Box
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (record.isPlaintextCaptured) "Entered Wrong Password (Attempt #${record.attemptNumber})" else "Encrypted 802.11 Handshake Failure",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(2.dp))
                        val displayText = when {
                            !record.isPlaintextCaptured -> record.enteredPassword
                            revealed -> record.enteredPassword.ifEmpty { "<empty string>" }
                            else -> "•".repeat(record.enteredPassword.length.coerceAtLeast(6))
                        }
                        Text(
                            text = displayText,
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (record.isPlaintextCaptured) {
                        IconButton(onClick = { revealed = !revealed }) {
                            Icon(
                                imageVector = if (revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Reveal/Hide Password"
                            )
                        }
                        IconButton(onClick = onCopyPassword) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy Password", tint = accent)
                        }
                    }
                }
            }

            // Source & Badges
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusBadge(
                    text = if (record.source == EventSource.CAPTIVE_PORTAL) "PLAINTEXT · CAPTIVE PORTAL" else record.source.label.uppercase(),
                    color = if (record.source == EventSource.CAPTIVE_PORTAL) MaterialTheme.colorScheme.crimsonAccent else MaterialTheme.colorScheme.amberAccent
                )
                if (record.wasAutoBlocked) {
                    StatusBadge(text = "AUTO-BLOCKED", color = MaterialTheme.colorScheme.crimsonAccent)
                }
                if (record.isRandomizedMac) {
                    StatusBadge(text = "Randomized MAC", color = MaterialTheme.colorScheme.purpleAccent)
                }
                if (record.ssid.isNotBlank()) {
                    StatusBadge(text = "SSID: ${record.ssid}", color = MaterialTheme.colorScheme.primary)
                }
            }

            // Captured Client Details
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "Client: ${record.vendor}${if (record.hostname.isNotBlank()) " (${record.hostname})" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "MAC: ${record.macAddress.ifBlank { "Unavailable on non-root" }}  ·  IP: ${record.ipAddress.ifBlank { "N/A" }}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (record.deviceInfo.isNotBlank()) {
                        Text(
                            text = "Device / OS: ${record.deviceInfo}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (record.failureReason.isNotBlank()) {
                        Text(
                            text = "Reason: ${record.failureReason}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (record.rawEvidence.isNotBlank()) {
                        Text(
                            text = "Evidence: ${record.rawEvidence}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (record.macAddress.isNotBlank() && record.macAddress != "IP:${record.ipAddress}") {
                    TextButton(onClick = onBlockMac) {
                        Icon(Icons.Rounded.Block, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.crimsonAccent)
                        Spacer(Modifier.width(4.dp))
                        Text("Block MAC", color = MaterialTheme.colorScheme.crimsonAccent)
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete entry", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ConnectionAttemptCard(
    attempt: ConnectionAttempt,
    onCopyDetails: () -> Unit
) {
    val accent = when (attempt.attemptType) {
        AttemptType.AUTH_FAILED_WRONG_PASSWORD, AttemptType.BLOCKED_BY_MAC_FILTER -> MaterialTheme.colorScheme.crimsonAccent
        AttemptType.PROBE_REQUEST, AttemptType.PORTAL_PASSWORD_ATTEMPT -> MaterialTheme.colorScheme.amberAccent
        AttemptType.AUTH_SUCCESS -> MaterialTheme.colorScheme.emeraldAccent
        AttemptType.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusBadge(text = attempt.attemptType.label, color = accent)
                Text(
                    text = formatTimestamp(attempt.timestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = attempt.detailSummary.ifBlank { attempt.reasonDescription },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "MAC: ${attempt.macAddress.ifBlank { "—" }} · IP: ${attempt.ipAddress.ifBlank { "—" }} · ${attempt.vendor}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (attempt.reasonDescription.isNotBlank() && attempt.reasonDescription != attempt.detailSummary) {
                Text(
                    text = attempt.reasonDescription,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusBadge(text = attempt.source.label, color = MaterialTheme.colorScheme.primary)
                    attempt.rssiDbm?.let { StatusBadge(text = "$it dBm", color = MaterialTheme.colorScheme.emeraldAccent) }
                }
                IconButton(onClick = onCopyDetails, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

@Composable
private fun SummaryPill(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.14f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = value, style = MaterialTheme.typography.titleLarge, color = color)
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun TabSegmentButton(
    selected: Boolean,
    title: String,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (selected) activeColor.copy(alpha = 0.22f) else Color.Transparent,
        modifier = modifier.clip(RoundedCornerShape(9.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(if (selected) activeColor.copy(alpha = 0.18f) else Color.Transparent)
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            TextButton(onClick = onClick, contentPadding = PaddingValues(0.dp)) {
                Text(
                    text = title,
                    color = if (selected) activeColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}
