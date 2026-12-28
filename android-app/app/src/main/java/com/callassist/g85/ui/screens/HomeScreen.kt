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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhoneForwarded
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.callassist.g85.data.AssistantConfig
import com.callassist.g85.data.AssistantMode
import com.callassist.g85.data.CallRecord
import com.callassist.g85.ui.AppTab
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    config: AssistantConfig,
    records: List<CallRecord>,
    corePermissionsGranted: Boolean,
    onToggleAssistant: (Boolean) -> Unit,
    onToggleAutoSms: (Boolean) -> Unit,
    onSelectMode: (AssistantMode) -> Unit,
    onOpenTab: (AppTab) -> Unit,
    onRequestCorePermissions: () -> Unit
) {
    val urgentCount = records.count { it.isUrgent }
    val smsCount = records.count { it.smsSent }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (config.assistantEnabled) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (config.assistantEnabled) "Assistant ACTIVE" else "Assistant PAUSED",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Moto G85 • ${config.activeMode.label} • ${config.language.label}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        Switch(
                            checked = config.assistantEnabled,
                            onCheckedChange = onToggleAssistant
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Free Auto-SMS Reply (Busy/Missed)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Jio recharge ke free SMS se caller ko message jayega",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = config.autoSmsEnabled,
                            onCheckedChange = onToggleAutoSms
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatCard("Total Logs", records.size.toString(), Modifier.weight(1f))
                StatCard("Urgent", urgentCount.toString(), Modifier.weight(1f))
                StatCard("Auto-SMS", smsCount.toString(), Modifier.weight(1f))
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Quick Mode Chunein",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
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
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Active Instruction: ${config.customInstruction}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { onOpenTab(AppTab.SIMULATOR) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Mic, contentDescription = null)
                    Spacer(modifier = Modifier.padding(horizontal = 3.dp))
                    Text("AI Demo Test")
                }
                OutlinedButton(
                    onClick = { onOpenTab(AppTab.JIO) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.PhoneForwarded, contentDescription = null)
                    Spacer(modifier = Modifier.padding(horizontal = 3.dp))
                    Text("Jio Codes")
                }
            }
        }

        item {
            OutlinedButton(
                onClick = onRequestCorePermissions,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Security, contentDescription = null)
                Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                Text(
                    if (corePermissionsGranted) {
                        "Call & Notification Permissions Active"
                    } else {
                        "Call & Notification Permissions Allow Karein"
                    }
                )
            }
        }

        item {
            Text(
                text = "Recent Assisted Calls",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (records.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Abhi koi call log nahi hai. Upar 'AI Demo Test' dabakar apne assistant ko voice/text se check karein!",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(records.take(3), key = { it.id }) { rec ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (rec.isUrgent) "URGENT • ${rec.callerName}" else rec.callerName,
                                fontWeight = FontWeight.Bold,
                                color = if (rec.isUrgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = formatShortTime(rec.timestampMillis),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Text(
                            text = rec.summary,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

fun formatShortTime(millis: Long): String {
    val sdf = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
    return sdf.format(Date(millis))
}
