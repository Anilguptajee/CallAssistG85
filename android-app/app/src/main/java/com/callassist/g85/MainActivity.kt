package com.callassist.g85

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.callassist.g85.ui.AppViewModel
import com.callassist.g85.ui.MainScreen
import com.callassist.g85.ui.theme.CallAssistTheme

class MainActivity : ComponentActivity() {

    private var onPermissionResultCallback: (() -> Unit)? = null

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        val msg = if (allGranted) {
            "Permissions allowed!"
        } else {
            "Kuch permissions denied hain — Phone Settings me allow karein."
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        onPermissionResultCallback?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val vm: AppViewModel = viewModel()
            CallAssistTheme {
                MainScreen(
                    viewModel = vm,
                    onRequestCorePermissions = { onDone ->
                        requestCorePermissions(onDone)
                    },
                    onRequestSmsPermission = { onDone ->
                        requestSmsPermission(onDone)
                    },
                    onRequestMicPermission = {
                        requestMicPermission()
                    }
                )
            }
        }
    }

    private fun isGranted(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestCorePermissions(onDone: () -> Unit) {
        onPermissionResultCallback = onDone
        val missing = mutableListOf<String>()
        if (!isGranted(Manifest.permission.READ_PHONE_STATE)) missing.add(Manifest.permission.READ_PHONE_STATE)
        if (!isGranted(Manifest.permission.READ_CALL_LOG)) missing.add(Manifest.permission.READ_CALL_LOG)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !isGranted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isEmpty()) {
            Toast.makeText(this, "Saare Call & Notification permissions pehle se allowed hain!", Toast.LENGTH_SHORT).show()
            onDone()
        } else {
            permissionsLauncher.launch(missing.toTypedArray())
        }
    }

    private fun requestSmsPermission(onDone: () -> Unit) {
        onPermissionResultCallback = onDone
        if (isGranted(Manifest.permission.SEND_SMS)) {
            Toast.makeText(this, "SMS permission pehle se allowed hai!", Toast.LENGTH_SHORT).show()
            onDone()
        } else {
            permissionsLauncher.launch(arrayOf(Manifest.permission.SEND_SMS))
        }
    }

    private fun requestMicPermission() {
        onPermissionResultCallback = null
        if (isGranted(Manifest.permission.RECORD_AUDIO)) {
            Toast.makeText(this, "Mic permission pehle se allowed hai!", Toast.LENGTH_SHORT).show()
        } else {
            permissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }
}
