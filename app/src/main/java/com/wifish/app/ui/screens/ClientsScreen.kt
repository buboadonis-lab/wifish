package com.wifish.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wifish.app.model.ClientAuthStatus
import com.wifish.app.model.ConnectedClient
import com.wifish.app.ui.components.CopyableFieldRow
import com.wifish.app.ui.components.EmptyStateCard
import com.wifish.app.ui.components.SignalBarsIndicator
import com.wifish.app.ui.components.StatusBadge
import com.wifish.app.ui.components.copyToClipboard
import com.wifish.app.ui.components.formatBytes
import com.wifish.app.ui.components.formatTimestamp
import com.wifish.app.ui.theme.amberAccent
import com.wifish.app.ui.theme.crimsonAccent
import com.wifish.app.ui.theme.emeraldAccent
import com.wifish.app.ui.theme.purpleAccent

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ClientsScreen(
    clients: List<ConnectedClient>,
    onSetBlocked: (String, Boolean) -> Unit,
    onAuthorizeClient: (String, Boolean) -> Unit,
    onUpdateLabel: (String, String, String) -> Unit,
    onDisconnectClient: (String) -> Unit,
    onDeleteClient: (Long) -> Unit,
    onClearAllClients: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("ALL") } // ALL, ONLINE, AUTHORIZED, BLOCKED
    var selectedClient by remember { mutableStateOf<ConnectedClient?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val filtered = remember(clients, searchQuery, filterMode) {
        clients.filter { c ->
            val matchesFilter = when (filterMode) {
                "ONLINE" -> c.isOnline && c.authStatus != ClientAuthStatus.BLOCKED
                "AUTHORIZED" -> c.portalAuthorized || c.authStatus == ClientAuthStatus.AUTHORIZED
                "BLOCKED" -> c.isManuallyBlocked || c.authStatus == ClientAuthStatus.BLOCKED
                else -> true
            }
            val q = searchQuery.trim().lowercase()
            val matchesQuery = q.isEmpty() ||
                c.macAddress.lowercase().contains(q) ||
                c.ipAddress.lowercase().contains(q) ||
                c.hostname.lowercase().contains(q) ||
                c.vendor.lowercase().contains(q) ||
                c.customLabel.lowercase().contains(q) ||
                c.deviceType.lowercase().contains(q)
            matchesFilter && matchesQuery
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear Client History?") },
            text = { Text("This will remove all stored client device records from local storage.") },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    onClearAllClients()
                }) { Text("Clear", color = MaterialTheme.colorScheme.crimsonAccent) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }

    selectedClient?.let { client ->
        ClientDetailSheet(
            client = client,
            onDismiss = { selectedClient = null },
            onSetBlocked = { blocked ->
                onSetBlocked(client.macAddress, blocked)
                selectedClient = null
            },
            onAuthorize = { auth ->
                onAuthorizeClient(client.macAddress, auth)
                selectedClient = null
            },
            onSaveLabel = { label, notes ->
                onUpdateLabel(client.macAddress, label, notes)
                selectedClient = null
            },
            onDisconnect = {
                onDisconnectClient(client.macAddress)
                selectedClient = null
            },
            onDelete = {
                onDeleteClient(client.id)
                selectedClient = null
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Connected & Identified Devices", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${clients.count { it.isOnline }} online · ${clients.size} total captured",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (clients.isNotEmpty()) {
                    TextButton(onClick = { showClearConfirm = true }) {
                        Text("Clear All", color = MaterialTheme.colorScheme.crimsonAccent)
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search MAC, IP, hostname, vendor...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL" to "All (${clients.size})", "ONLINE" to "Online", "AUTHORIZED" to "Authorized", "BLOCKED" to "Blocked").forEach { (key, label) ->
                    FilterChip(
                        selected = filterMode == key,
                        onClick = { filterMode = key },
                        label = { Text(label) }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                EmptyStateCard(
                    title = if (clients.isEmpty()) "No Devices Identified Yet" else "No Matching Devices",
                    description = if (clients.isEmpty())
                        "Devices joining or attempting to connect to your hotspot will appear here with MAC, IP, vendor OUI, OS fingerprint, signal strength, and auth status."
                    else
                        "Try clearing your search query or switching filters."
                )
            }
        } else {
            items(filtered, key = { "${it.id}_${it.macAddress}" }) { client ->
                ClientListCard(client = client, onClick = { selectedClient = client })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClientListCard(
    client: ConnectedClient,
    onClick: () -> Unit
) {
    val isBlocked = client.isManuallyBlocked || client.authStatus == ClientAuthStatus.BLOCKED
    val statusColor = when {
        isBlocked -> MaterialTheme.colorScheme.crimsonAccent
        client.authStatus == ClientAuthStatus.AUTHORIZED -> MaterialTheme.colorScheme.emeraldAccent
        client.authStatus == ClientAuthStatus.PORTAL_PENDING -> MaterialTheme.colorScheme.amberAccent
        client.isOnline -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val deviceIcon = resolveDeviceIcon(client.deviceType)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (client.wrongPasswordCount > 0) MaterialTheme.colorScheme.crimsonAccent.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = statusColor.copy(alpha = 0.15f),
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(imageVector = deviceIcon, contentDescription = null, tint = statusColor, modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    val primaryTitle = client.customLabel.ifBlank {
                        client.hostname.ifBlank { client.vendor.ifBlank { client.macAddress } }
                    }
                    Text(
                        text = primaryTitle,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${client.vendor} · ${client.deviceType}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                StatusBadge(text = client.authStatus.label, color = statusColor)
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "MAC: ${client.macAddress}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (client.ipAddress.isNotBlank()) {
                        Text(
                            text = "IP: ${client.ipAddress}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                SignalBarsIndicator(rssiDbm = client.rssiDbm)
            }

            if (client.isRandomizedMac || client.wrongPasswordCount > 0 || client.osInfo.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (client.osInfo.isNotBlank()) {
                        StatusBadge(text = client.osInfo, color = MaterialTheme.colorScheme.primary)
                    }
                    if (client.isRandomizedMac) {
                        StatusBadge(text = "Randomized MAC", color = MaterialTheme.colorScheme.purpleAccent)
                    }
                    if (client.wrongPasswordCount > 0) {
                        StatusBadge(
                            text = "${client.wrongPasswordCount} Wrong Pwd",
                            color = MaterialTheme.colorScheme.crimsonAccent
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ClientDetailSheet(
    client: ConnectedClient,
    onDismiss: () -> Unit,
    onSetBlocked: (Boolean) -> Unit,
    onAuthorize: (Boolean) -> Unit,
    onSaveLabel: (String, String) -> Unit,
    onDisconnect: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var labelInput by remember(client.id) { mutableStateOf(client.customLabel) }
    var notesInput by remember(client.id) { mutableStateOf(client.notes) }
    val isBlocked = client.isManuallyBlocked || client.authStatus == ClientAuthStatus.BLOCKED

    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = client.customLabel.ifBlank { client.hostname.ifBlank { client.vendor } },
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = "${client.vendor} · ${client.deviceType}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusBadge(
                        text = client.authStatus.label,
                        color = when {
                            isBlocked -> MaterialTheme.colorScheme.crimsonAccent
                            client.authStatus == ClientAuthStatus.AUTHORIZED -> MaterialTheme.colorScheme.emeraldAccent
                            else -> MaterialTheme.colorScheme.amberAccent
                        }
                    )
                }
            }

            item {
                CopyableFieldRow(
                    label = "MAC Address${if (client.isRandomizedMac) " (Locally Administered / Private)" else ""}",
                    value = client.macAddress,
                    onCopy = { copyToClipboard(context, "MAC Address", client.macAddress) }
                )
            }

            item {
                CopyableFieldRow(
                    label = "IP Address",
                    value = client.ipAddress.ifBlank { "Not assigned" },
                    onCopy = { copyToClipboard(context, "IP Address", client.ipAddress) }
                )
            }

            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DetailKv("Vendor / OUI", client.vendor)
                        DetailKv("Hostname", client.hostname.ifBlank { "Not captured" })
                        DetailKv("Device Type", client.deviceType)
                        DetailKv("OS / Browser Fingerprint", client.osInfo.ifBlank { "Not captured" })
                        DetailKv("Signal Strength", client.rssiDbm?.let { "$it dBm" } ?: "N/A")
                        DetailKv("Frequency / Channel", buildFreqText(client.frequencyMhz, client.channel))
                        DetailKv("Traffic (RX / TX)", "${formatBytes(client.rxBytes)} / ${formatBytes(client.txBytes)}")
                        DetailKv("First Seen", formatTimestamp(client.firstSeenMs))
                        DetailKv("Last Seen", formatTimestamp(client.lastSeenMs))
                        DetailKv("Total Connections", client.totalConnections.toString())
                        DetailKv("Failed Auth / Wrong Passwords", "${client.failedAuthCount} failed · ${client.wrongPasswordCount} wrong pwd")
                        if (client.userAgent.isNotBlank()) {
                            DetailKv("User-Agent", client.userAgent)
                        }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = labelInput,
                    onValueChange = { labelInput = it },
                    label = { Text("Custom Device Label") },
                    placeholder = { Text("e.g. Living Room iPhone") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = notesInput,
                    onValueChange = { notesInput = it },
                    label = { Text("Notes") },
                    placeholder = { Text("Optional admin notes") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { onSaveLabel(labelInput, notesInput) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save Label & Notes")
                }
            }

            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (!isBlocked) {
                        Button(
                            onClick = { onAuthorize(!client.portalAuthorized) },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.emeraldAccent)
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (client.portalAuthorized) "Revoke Portal Auth" else "Authorize Client")
                        }
                    }
                    Button(
                        onClick = { onSetBlocked(!isBlocked) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isBlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.crimsonAccent
                        )
                    ) {
                        Icon(Icons.Rounded.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isBlocked) "Unblock MAC" else "Block MAC")
                    }
                    OutlinedButton(onClick = onDisconnect) {
                        Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Kick (Root)")
                    }
                    OutlinedButton(onClick = onDelete) {
                        Text("Delete Record", color = MaterialTheme.colorScheme.crimsonAccent)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailKv(key: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = key,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(140.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun buildFreqText(freqMhz: Int?, channel: Int?): String {
    return when {
        freqMhz != null && channel != null -> "$freqMhz MHz (Ch $channel)"
        freqMhz != null -> "$freqMhz MHz"
        channel != null -> "Ch $channel"
        else -> "N/A"
    }
}

private fun resolveDeviceIcon(deviceType: String): ImageVector {
    val lower = deviceType.lowercase()
    return when {
        lower.contains("laptop") || lower.contains("desktop") || lower.contains("macbook") -> Icons.Rounded.Laptop
        lower.contains("iot") || lower.contains("embedded") || lower.contains("raspberry") -> Icons.Rounded.Memory
        lower.contains("router") || lower.contains("network") -> Icons.Rounded.Router
        lower.contains("phone") || lower.contains("mobile") || lower.contains("tablet") -> Icons.Rounded.PhoneAndroid
        else -> Icons.Rounded.Devices
    }
}
