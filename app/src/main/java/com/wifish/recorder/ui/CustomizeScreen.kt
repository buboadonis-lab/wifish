package com.wifish.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wifish.recorder.model.PortalPageConfig

@Composable
fun CustomizeScreen(
    config: PortalPageConfig,
    onConfigChange: (PortalPageConfig) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Fake login page",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Everything on the page people see after joining. Edits apply instantly — even while the hotspot is running.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("What the page says", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                PortalField(
                    label = "Fake headline",
                    value = config.heading,
                    onValueChange = { onConfigChange(config.copy(heading = it)) }
                )
                PortalField(
                    label = "Browser tab title",
                    value = config.pageTitle,
                    onValueChange = { onConfigChange(config.copy(pageTitle = it)) }
                )
                PortalField(
                    label = "Fake information text",
                    value = config.message,
                    onValueChange = { onConfigChange(config.copy(message = it)) },
                    minLines = 3
                )
                PortalField(
                    label = "Small print (footer)",
                    value = config.footerText,
                    onValueChange = { onConfigChange(config.copy(footerText = it)) },
                    minLines = 2
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Password prompt", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                PortalField(
                    label = "Field label",
                    value = config.passwordLabel,
                    onValueChange = { onConfigChange(config.copy(passwordLabel = it)) }
                )
                PortalField(
                    label = "Field placeholder",
                    value = config.passwordHint,
                    onValueChange = { onConfigChange(config.copy(passwordHint = it)) }
                )
                PortalField(
                    label = "Button text",
                    value = config.buttonText,
                    onValueChange = { onConfigChange(config.copy(buttonText = it)) }
                )
                PortalField(
                    label = "Accent color (hex)",
                    value = config.themeColorHex,
                    onValueChange = { onConfigChange(config.copy(themeColorHex = it)) },
                    supporting = "CSS hex color, e.g. #0ea5e9. Invalid values fall back to blue."
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("After they submit", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                PortalField(
                    label = "Success headline",
                    value = config.successTitle,
                    onValueChange = { onConfigChange(config.copy(successTitle = it)) }
                )
                PortalField(
                    label = "Success message",
                    value = config.successMessage,
                    onValueChange = { onConfigChange(config.copy(successMessage = it)) },
                    minLines = 2
                )
                OutlinedTextField(
                    value = config.accessPassword,
                    onValueChange = { onConfigChange(config.copy(accessPassword = it)) },
                    label = { Text("Optional 'correct' password") },
                    supportingText = {
                        Text("Blank (recommended) = record everything and show the success page to everyone. If set, only this password succeeds — every other entry is still recorded, then shown a retry page. Never displayed on the page.")
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PortalField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    minLines: Int = 1,
    supporting: String? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        supportingText = supporting?.let { { Text(it) } },
        minLines = minLines,
        modifier = Modifier.fillMaxWidth()
    )
}
