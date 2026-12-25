package com.wifish.app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wifish.app.model.EventSeverity
import com.wifish.app.model.HotspotEvent
import com.wifish.app.model.MacFilterMode
import com.wifish.app.model.MacFilterRule
import com.wifish.app.ui.components.EmptyStateCard
import com.wifish.app.ui.components.StatusBadge
import com.wifish.app.ui.components.formatTimestamp
import com.wifish.app.ui.theme.amberAccent
import com.wifish.app.ui.theme.crimsonAccent
import com.wifish.app.ui.theme.emeraldAccent

@Composable
fun LogsAndRulesScreen(
    events: List<HotspotEvent>,
    macRules: List<MacFilterRule>,
    onAddMacRule: (String, MacFilterMode, String, String) -> Unit,
    onDeleteMacRule: (Long) -> Unit,
    onClearEvents: () -> Unit,
    onExportLogs: (String) -> Unit
) {
    var selectedTab by remember { mutableStateOf(0) } // 0=MAC Rules, 1=Event Logs
    var showAddRuleDialog by remember { mutableStateOf(false) }
    var eventSeverityFilter by remember { mutableStateOf("ALL") }

    if (showAddRuleDialog) {
        var macInput by remember { mutableStateOf("") }
        var labelInput by remember { mutableStateOf("") }
        var reasonInput by remember { mutableStateOf("") }
        var ruleType by remember { mutableStateOf(MacFilterMode.BLOCKLIST) }

        AlertDialog(
            onDismissRequest = { showAddRuleDialog = false },
            title = { Text("Add MAC Filter Rule") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = ruleType == MacFilterMode.BLOCKLIST,
                            onClick = { ruleType = MacFilterMode.BLOCKLIST },
                            label = { Text("Blocklist") }
                        )
                        FilterChip(
                            selected = ruleType == MacFilterMode.ALLOWLIST,
                            onClick = { ruleType = MacFilterMode.ALLOWLIST },
                            label = { Text("Allowlist") }
                        )
                    }
                    OutlinedTextField(
                        value = macInput,
                        onValueChange = { macInput = it.uppercase() },
                        label = { Text("MAC Address (AA:BB:CC:DD:EE:FF)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = labelInput,
                        onValueChange = { labelInput = it },
                        label = { Text("Label (e.g. Personal iPad)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = reasonInput,
                        onValueChange = { reasonInput = it },
                        label = { Text("Reason / Note") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddMacRule(macInput, ruleType, labelInput, reasonInput)
                        showAddRuleDialog = false
                    },
                    enabled = macInput.isNotBlank()
                ) { Text("Add Rule") }
            },
            dismissButton = {
                TextButton(onClick = { showAddRuleDialog = false }) { Text("Cancel") }
            }
        )
    }

    val filteredEvents = remember(events, eventSeverityFilter) {
        if (eventSeverityFilter == "ALL") events else events.filter { it.severity.name == eventSeverityFilter }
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
                    Text("Rules & Event Logs", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Manage MAC access control & export audit trails",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { onExportLogs("JSON") }) {
                        Icon(Icons.Rounded.Share, contentDescription = "Export JSON")
                    }
                    IconButton(onClick = { onExportLogs("CSV") }) {
                        Text("CSV", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = if (selectedTab == 0) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.Transparent,
                    modifier = Modifier.weight(1f)
                ) {
                    TextButton(onClick = { selectedTab = 0 }) {
                        Text(
                            "MAC Rules (${macRules.size})",
                            color = if (selectedTab == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = if (selectedTab == 1) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else androidx.compose.ui.graphics.Color.Transparent,
                    modifier = Modifier.weight(1f)
                ) {
                    TextButton(onClick = { selectedTab = 1 }) {
                        Text(
                            "System Logs (${events.size})",
                            color = if (selectedTab == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
        }

        if (selectedTab == 0) {
            item {
                Button(
                    onClick = { showAddRuleDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Allowlist / Blocklist MAC Rule")
                }
            }

            if (macRules.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "No MAC Rules Configured",
                        description = "Add trusted MAC addresses to your Allowlist or deny unwanted devices in your Blocklist. Rules are applied on Captive Portal access and root hostapd ACL files."
                    )
                }
            } else {
                items(macRules, key = { it.id }) { rule ->
                    val isBlock = rule.ruleType == MacFilterMode.BLOCKLIST
                    val color = if (isBlock) MaterialTheme.colorScheme.crimsonAccent else MaterialTheme.colorScheme.emeraldAccent
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = rule.macAddress,
                                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace)
                                    )
                                    StatusBadge(text = rule.ruleType.label.uppercase(), color = color)
                                }
                                if (rule.label.isNotBlank()) {
                                    Text(text = rule.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                }
                                if (rule.reason.isNotBlank()) {
                                    Text(
                                        text = rule.reason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "Added ${formatTimestamp(rule.createdAtMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDeleteMacRule(rule.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete rule", tint = MaterialTheme.colorScheme.crimsonAccent)
                            }
                        }
                    }
                }
            }
        } else {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("ALL" to "All", "ALERT" to "Alerts", "WARNING" to "Warn", "INFO" to "Info").forEach { (key, label) ->
                        FilterChip(
                            selected = eventSeverityFilter == key,
                            onClick = { eventSeverityFilter = key },
                            label = { Text(label) }
                        )
                    }
                }
            }

            if (filteredEvents.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "No Event Logs Yet",
                        description = "System events, hostapd state changes, captive portal activity, and security alerts will be recorded here."
                    )
                }
            } else {
                items(filteredEvents, key = { it.id }) { ev ->
                    val sevColor = when (ev.severity) {
                        EventSeverity.ALERT -> MaterialTheme.colorScheme.crimsonAccent
                        EventSeverity.WARNING -> MaterialTheme.colorScheme.amberAccent
                        EventSeverity.INFO -> MaterialTheme.colorScheme.emeraldAccent
                        EventSeverity.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                StatusBadge(text = "${ev.tag} · ${ev.severity.label}", color = sevColor)
                                Text(
                                    text = formatTimestamp(ev.timestampMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(text = ev.message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                item {
                    OutlinedButton(
                        onClick = onClearEvents,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.crimsonAccent)
                        Spacer(Modifier.width(6.dp))
                        Text("Clear Event Logs", color = MaterialTheme.colorScheme.crimsonAccent)
                    }
                }
            }
        }
    }
}
