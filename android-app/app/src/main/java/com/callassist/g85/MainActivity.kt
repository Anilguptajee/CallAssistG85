package com.callassist.g85

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.viewmodel.compose.viewModel
import com.callassist.g85.ui.AppViewModel
import com.callassist.g85.ui.MainScreen
import com.callassist.g85.ui.theme.CallAssistTheme

class MainActivity : ComponentActivity() {

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* Permissions state is checked dynamically by each feature */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val vm: AppViewModel = viewModel()
            CallAssistTheme {
                MainScreen(
                    viewModel = vm,
                    onRequestCorePermissions = { requestCorePermissions() },
                    onRequestSmsPermission = { requestSmsPermission() },
                    onRequestMicPermission = { requestMicPermission() }
                )
            }
        }
    }

    private fun requestCorePermissions() {
        val list = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionsLauncher.launch(list.toTypedArray())
    }

    private fun requestSmsPermission() {
        permissionsLauncher.launch(arrayOf(Manifest.permission.SEND_SMS))
    }

    private fun requestMicPermission() {
        permissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
    }
}
