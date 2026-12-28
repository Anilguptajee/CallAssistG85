package com.callassist.g85.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.callassist.g85.data.AssistantConfig
import com.callassist.g85.data.AssistantLanguage
import com.callassist.g85.data.AssistantMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InstructionsScreen(
    config: AssistantConfig,
    smsPermissionGranted: Boolean,
    pushInstructionStatus: String?,
    isPushingInstructions: Boolean,
    onPushInstructions: () -> Unit,
    onUpdateConfig: ((AssistantConfig) -> AssistantConfig) -> Unit,
    onSelectMode: (AssistantMode) -> Unit,
    onRequestSmsPermission: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Aapki Profile & Language",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = config.ownerName,
                    onValueChange = { v -> onUpdateConfig { it.copy(ownerName = v) } },
                    label = { Text("Aapka Naam (AI caller ko batayega)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Text(
                    text = "AI ki Bhasha (Language)",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistantLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = config.language == lang,
                            onClick = { onUpdateConfig { it.copy(language = lang) } },
                            label = { Text(lang.label) }
                        )
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Preset Mode & Custom Instruction",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AssistantMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.activeMode == mode,
                            onClick = { onSelectMode(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = config.customInstruction,
                    onValueChange = { v ->
                        onUpdateConfig {
                            it.copy(activeMode = AssistantMode.CUSTOM, customInstruction = v)
                        }
                    },
                    label = { Text("AI ko kya instruction dena hai?") },
                    placeholder = { Text("e.g. Main Patna me kaam se bahar hu, shaam 7 baje call back karunga...") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    maxLines = 6
                )
                Text(
                    text = "Tip: Jitna clear instruction likhenge, AI caller ko utna hi sahi jawab dega.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onPushInstructions,
                    enabled = !isPushingInstructions && config.backendBaseUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (isPushingInstructions) "Updating Live AI..." else "Push to Live Exotel AI Call"
                    )
                }
                if (!pushInstructionStatus.isNullOrBlank()) {
                    Text(
                        text = pushInstructionStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (pushInstructionStatus.startsWith("SUCCESS")) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Free Auto-SMS Reply Template",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = config.autoSmsTemplate,
                    onValueChange = { v -> onUpdateConfig { it.copy(autoSmsTemplate = v) } },
                    label = { Text("SMS message ({name} aur {link} use kar sakte hain)") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    maxLines = 5
                )
                OutlinedTextField(
                    value = config.webAssistantLink,
                    onValueChange = { v -> onUpdateConfig { it.copy(webAssistantLink = v) } },
                    label = { Text("Free AI Web Link (optional, backend deploy ke baad)") },
                    placeholder = { Text("https://aapka-assist.onrender.com/assist") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Text(
                    text = "Preview: ${config.buildSmsText()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onRequestSmsPermission) {
                        Text(
                            if (smsPermissionGranted) "SMS Permission Active" else "Allow SMS Permission"
                        )
                    }
                    Button(
                        onClick = {
                            onUpdateConfig {
                                it.copy(smsCooldownMinutes = if (it.smsCooldownMinutes == 10) 30 else 10)
                            }
                        }
                    ) {
                        Text("Cooldown: ${config.smsCooldownMinutes}m")
                    }
                }
            }
        }
    }
}
