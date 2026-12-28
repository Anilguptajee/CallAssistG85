package com.callassist.g85.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat

object SmsReplyHelper {

    fun hasSmsPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun sendAutoReply(context: Context, phoneNumber: String, message: String): Boolean {
        if (!hasSmsPermission(context)) return false
        val cleaned = phoneNumber.trim()
        val digits = cleaned.filter { it.isDigit() }
        if (digits.length < 10 || message.isBlank()) return false

        return try {
            val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }

            val parts = smsManager.divideMessage(message)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(cleaned, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(cleaned, null, message, null, null)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
