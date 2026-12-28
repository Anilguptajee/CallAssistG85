package com.callassist.g85.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.callassist.g85.data.AssistantConfig
import com.callassist.g85.data.ForwardingAction

@Composable
fun JioForwardingScreen(
    config: AssistantConfig,
    onUpdateVirtualNumber: (String) -> Unit
) {
    val context = LocalContext.current
    val cleanNumber = config.virtualForwardNumber.filter { it.isDigit() || it == '+' }.take(13)
    val digitsOnlyCount = cleanNumber.count { it.isDigit() }

    val actions = listOf(
        ForwardingAction(
            title = "Busy Hone Par Forward (*405*)",
            subtitle = "Jab aap dusri call par hon",
            codePrefix = "*405*",
            deactivateCode = "*406",
            needsNumber = true
        ),
        ForwardingAction(
            title = "Unreachable / Off Hone Par (*409*)",
            subtitle = "Jab network na ho ya phone switch off ho",
            codePrefix = "*409*",
            deactivateCode = "*410",
            needsNumber = true
        ),
        ForwardingAction(
            title = "Call Na Uthane Par (*403*)",
            subtitle = "Ring hone ke baad answer na karein",
            codePrefix = "*403*",
            deactivateCode = "*404",
            needsNumber = true
        )
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Jio Bihar Call Forwarding Helper",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Jab aap future me second SIM ya virtual number (Exotel/Plivo) lein, to uska 10-digit number neeche dalein. Buttons seedha aapke Moto G85 ke Dialer me code khol denge.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        OutlinedTextField(
            value = config.virtualForwardNumber,
            onValueChange = { raw ->
                val filtered = raw.filterIndexed { idx, ch -> ch.isDigit() || (ch == '+' && idx == 0) }.take(13)
                onUpdateVirtualNumber(filtered)
            },
            label = { Text("Forwarding Number (10/11-digit, e.g. 08040270527)") },
            placeholder = { Text("e.g. 08040270527") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        actions.forEach { action ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(action.title, fontWeight = FontWeight.SemiBold)
                    Text(
                        action.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { openDialer(context, "${action.codePrefix}$cleanNumber") },
                            enabled = digitsOnlyCount >= 10,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Dial Activate")
                        }
                        OutlinedButton(
                            onClick = { openDialer(context, action.deactivateCode) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Band (${action.deactivateCode})")
                        }
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Check & Emergency Reset", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { openDialer(context, "*#21#") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Status (*#21#)")
                    }
                    Button(
                        onClick = { openDialer(context, "##002#") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Sab Band (##002#)")
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Important Note & Safety", fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "• DoT rules ke karan kuch codes band/limited ho sakte hain. Agar code na chale to MyJio App → Profile → Mobile Settings → Service Settings → Call Forwarding use karein.\n• Kisi anjaan vyakti ke kehne par kabhi bhi forwarding code dial na karein.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

private fun openDialer(context: Context, code: String) {
    val encoded = Uri.encode(code)
    val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$encoded"))
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}
