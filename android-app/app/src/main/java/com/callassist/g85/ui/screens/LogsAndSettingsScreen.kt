package com.callassist.g85.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.callassist.g85.data.AssistantConfig
import com.callassist.g85.data.CallRecord

@Composable
fun LogsAndSettingsScreen(
    config: AssistantConfig,
    records: List<CallRecord>,
    geminiTestStatus: String?,
    isTestingGemini: Boolean,
    cloudSyncStatus: String?,
    isCloudSyncing: Boolean,
    onTestGemini: () -> Unit,
    onSyncLiveCalls: () -> Unit,
    onUpdateConfig: ((AssistantConfig) -> AssistantConfig) -> Unit,
    onDeleteRecord: (String) -> Unit,
    onClearAll: () -> Unit
) {
    var expandedId by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Optional AI & Backend Settings",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Khali chhodne par bhi App 100% Free Local Hinglish AI me chalega. Real Gemini AI ke liye free API key dal sakte hain.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = config.geminiApiKey,
                        onValueChange = { v -> onUpdateConfig { it.copy(geminiApiKey = v) } },
                        label = { Text("Gemini API Key (AQ. ya AIza...)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = config.geminiModel,
                        onValueChange = { v -> onUpdateConfig { it.copy(geminiModel = v) } },
                        label = { Text("Model Name (khali = Auto-detect Flash)") },
                        placeholder = { Text("e.g. gemini-3.8-flash (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = onTestGemini,
                        enabled = !isTestingGemini && config.geminiApiKey.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isTestingGemini) "Testing..." else "Test Gemini Connection")
                    }
                    if (!geminiTestStatus.isNullOrBlank()) {
                        Text(
                            text = geminiTestStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (geminiTestStatus.startsWith("SUCCESS")) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                    OutlinedTextField(
                        value = config.backendBaseUrl,
                        onValueChange = { v -> onUpdateConfig { it.copy(backendBaseUrl = v) } },
                        label = { Text("Backend Server URL (Live Exotel AI)") },
                        placeholder = { Text("https://callassist-g85-backend.onrender.com") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = onSyncLiveCalls,
                        enabled = !isCloudSyncing && config.backendBaseUrl.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isCloudSyncing) "Syncing..." else "Sync Live Exotel Calls")
                    }
                    if (!cloudSyncStatus.isNullOrBlank()) {
                        Text(
                            text = cloudSyncStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (cloudSyncStatus.startsWith("SUCCESS")) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Call Summary Inbox (${records.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (records.isNotEmpty()) {
                    OutlinedButton(onClick = onClearAll) {
                        Text("Clear All")
                    }
                }
            }
        }

        if (records.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Abhi koi call summary save nahi hui hai.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            items(records, key = { it.id }) { rec ->
                val isExpanded = expandedId == rec.id
                Card(
                    onClick = { expandedId = if (isExpanded) null else rec.id },
                    colors = CardDefaults.cardColors(
                        containerColor = if (rec.isUrgent) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (rec.isUrgent) "URGENT • ${rec.callerName}" else rec.callerName,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${rec.source.badge} • ${formatShortTime(rec.timestampMillis)}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            IconButton(onClick = { onDeleteRecord(rec.id) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete")
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(rec.summary, style = MaterialTheme.typography.bodyMedium)
                        if (isExpanded && rec.transcript.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Transcript:\n${rec.transcript}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}
