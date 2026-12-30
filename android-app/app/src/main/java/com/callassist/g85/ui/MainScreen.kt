package com.callassist.g85.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhoneForwarded
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.callassist.g85.ui.screens.HomeScreen
import com.callassist.g85.ui.screens.InstructionsScreen
import com.callassist.g85.ui.screens.JioForwardingScreen
import com.callassist.g85.ui.screens.LogsAndSettingsScreen
import com.callassist.g85.ui.screens.SimulatorScreen

enum class AppTab(val title: String, val navLabel: String, val icon: ImageVector) {
    HOME("CallAssist G85", "Home", Icons.Outlined.Home),
    INSTRUCT("AI Instructions", "Rules", Icons.Outlined.Tune),
    SIMULATOR("AI Voice Demo", "Demo", Icons.Outlined.Mic),
    JIO("Jio Forwarding", "Jio", Icons.Outlined.PhoneForwarded),
    LOGS("Inbox & Settings", "Inbox", Icons.Outlined.History)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: AppViewModel,
    onRequestCorePermissions: (() -> Unit) -> Unit,
    onRequestSmsPermission: (() -> Unit) -> Unit,
    onRequestMicPermission: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var permTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permTick++
                viewModel.refreshRecords()
                viewModel.autoSyncIfNeeded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val corePermissionsGranted = remember(permTick) {
        val phoneOk = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        val logOk = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        phoneOk && logOk && notifOk
    }

    val smsPermissionGranted = remember(permTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
    }

    var activeTab by rememberSaveable { mutableStateOf(AppTab.HOME) }
    val config by viewModel.config.collectAsState()
    val records by viewModel.records.collectAsState()
    val simulator by viewModel.simulator.collectAsState()
    val geminiTestStatus by viewModel.geminiTestStatus.collectAsState()
    val isTestingGemini by viewModel.isTestingGemini.collectAsState()
    val cloudSyncStatus by viewModel.cloudSyncStatus.collectAsState()
    val isCloudSyncing by viewModel.isCloudSyncing.collectAsState()
    val pushInstructionStatus by viewModel.pushInstructionStatus.collectAsState()
    val isPushingInstructions by viewModel.isPushingInstructions.collectAsState()

    LaunchedEffect(activeTab) {
        if (activeTab == AppTab.HOME || activeTab == AppTab.LOGS) {
            viewModel.refreshRecords()
            viewModel.autoSyncIfNeeded()
        }
        permTick++
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(activeTab.title) }
            )
        },
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.navLabel) },
                        label = { Text(tab.navLabel) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (activeTab) {
                AppTab.HOME -> HomeScreen(
                    config = config,
                    records = records,
                    corePermissionsGranted = corePermissionsGranted,
                    onToggleAssistant = { enabled ->
                        viewModel.updateConfig { it.copy(assistantEnabled = enabled) }
                    },
                    onToggleAutoSms = { enabled ->
                        if (enabled) onRequestSmsPermission { permTick++ }
                        viewModel.updateConfig { it.copy(autoSmsEnabled = enabled) }
                    },
                    onSelectMode = { mode -> viewModel.selectMode(mode) },
                    onOpenTab = { tab -> activeTab = tab },
                    onRequestCorePermissions = {
                        onRequestCorePermissions { permTick++ }
                    }
                )

                AppTab.INSTRUCT -> InstructionsScreen(
                    config = config,
                    smsPermissionGranted = smsPermissionGranted,
                    pushInstructionStatus = pushInstructionStatus,
                    isPushingInstructions = isPushingInstructions,
                    onPushInstructions = { viewModel.pushInstructionsToLiveServer() },
                    onUpdateConfig = { transform -> viewModel.updateConfig(transform) },
                    onSelectMode = { mode -> viewModel.selectMode(mode) },
                    onRequestSmsPermission = {
                        onRequestSmsPermission { permTick++ }
                    }
                )

                AppTab.SIMULATOR -> SimulatorScreen(
                    config = config,
                    state = simulator,
                    onSendMessage = { text, speak ->
                        viewModel.sendSimulatedCallerMessage(text, speak)
                    },
                    onReset = { viewModel.resetSimulator() },
                    onSaveSummary = { name, num ->
                        viewModel.saveSimulatorCallToInbox(name, num)
                    },
                    onToggleAutoSpeak = { enabled ->
                        viewModel.updateConfig { it.copy(voiceAutoSpeak = enabled) }
                    },
                    onRequestMicPermission = onRequestMicPermission
                )

                AppTab.JIO -> JioForwardingScreen(
                    config = config,
                    onUpdateVirtualNumber = { num ->
                        viewModel.updateConfig { it.copy(virtualForwardNumber = num) }
                    }
                )

                AppTab.LOGS -> LogsAndSettingsScreen(
                    config = config,
                    records = records,
                    geminiTestStatus = geminiTestStatus,
                    isTestingGemini = isTestingGemini,
                    cloudSyncStatus = cloudSyncStatus,
                    isCloudSyncing = isCloudSyncing,
                    onTestGemini = { viewModel.testGeminiKey() },
                    onSyncLiveCalls = { viewModel.syncLiveCalls() },
                    onUpdateConfig = { transform -> viewModel.updateConfig(transform) },
                    onDeleteRecord = { id -> viewModel.deleteRecord(id) },
                    onClearAll = { viewModel.clearAllRecords() }
                )
            }
        }
    }
}
