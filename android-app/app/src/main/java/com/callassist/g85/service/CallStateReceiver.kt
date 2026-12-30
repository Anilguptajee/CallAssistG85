package com.callassist.g85.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import com.callassist.g85.data.CallRecord
import com.callassist.g85.data.CallSource
import com.callassist.g85.data.PrefsStore

/**
 * Listens for incoming call transitions on Moto G85:
 * RINGING -> IDLE (without OFFHOOK) means Missed / Rejected / Busy call.
 *
 * When enabled:
 * - Saves a CallRecord locally into the Call Inbox
 * - Sends an optional FREE Auto-SMS reply (with cooldown so never spams)
 * - Shows a clear notification
 */
class CallStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val stateStr = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        @Suppress("DEPRECATION")
        val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)

        val statePrefs = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        val lastState = statePrefs.getString(KEY_LAST_STATE, TelephonyManager.EXTRA_STATE_IDLE)
        val savedNumber = statePrefs.getString(KEY_LAST_NUMBER, "") ?: ""

        when (stateStr) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                statePrefs.edit()
                    .putString(KEY_LAST_STATE, stateStr)
                    .putString(KEY_LAST_NUMBER, incomingNumber.orEmpty().ifBlank { savedNumber })
                    .putBoolean(KEY_WAS_RINGING, true)
                    .putBoolean(KEY_WAS_ANSWERED, false)
                    .apply()
            }

            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                statePrefs.edit()
                    .putString(KEY_LAST_STATE, stateStr)
                    .putBoolean(KEY_WAS_ANSWERED, true)
                    .apply()
            }

            TelephonyManager.EXTRA_STATE_IDLE -> {
                val wasRinging = statePrefs.getBoolean(KEY_WAS_RINGING, false)
                val wasAnswered = statePrefs.getBoolean(KEY_WAS_ANSWERED, false)
                val number = savedNumber.ifBlank { incomingNumber.orEmpty() }

                statePrefs.edit()
                    .putString(KEY_LAST_STATE, stateStr)
                    .putString(KEY_LAST_NUMBER, "")
                    .putBoolean(KEY_WAS_RINGING, false)
                    .putBoolean(KEY_WAS_ANSWERED, false)
                    .apply()

                if (wasRinging && !wasAnswered && lastState != TelephonyManager.EXTRA_STATE_IDLE) {
                    handleMissedCall(context, number)
                }
            }
        }
    }

    private fun handleMissedCall(context: Context, callerNumber: String) {
        val store = PrefsStore(context)
        val config = store.loadConfig()
        if (!config.assistantEnabled) return

        val displayNumber = callerNumber.ifBlank { "Unknown Number" }
        var smsSent = false

        if (config.autoSmsEnabled &&
            callerNumber.isNotBlank() &&
            store.canSendSmsTo(callerNumber, config.smsCooldownMinutes)
        ) {
            smsSent = SmsReplyHelper.sendAutoReply(
                context = context,
                phoneNumber = callerNumber,
                message = config.buildSmsText()
            )
            if (smsSent) {
                store.markSmsSentTo(callerNumber)
            }
        }

        val summary = if (smsSent) {
            "Missed call (${config.activeMode.label}) — Auto-SMS bhej diya gaya."
        } else if (config.autoSmsEnabled && callerNumber.isBlank()) {
            "Missed call — Number hidden/unavailable (READ_CALL_LOG permission check karein)."
        } else {
            "Missed call (${config.activeMode.label}) — Inbox me record kiya gaya."
        }

        val record = CallRecord(
            callerName = displayNumber,
            callerNumber = displayNumber,
            source = if (smsSent) CallSource.AUTO_SMS else CallSource.MISSED_CALL,
            summary = summary,
            transcript = if (smsSent) "Auto-SMS: ${config.buildSmsText()}" else "Auto-SMS off ya cooldown active tha.",
            isUrgent = false,
            smsSent = smsSent
        )
        store.addCallRecord(record)

        NotificationHelper.showCallAlert(
            context = context,
            title = if (smsSent) "Auto-SMS Sent" else "Missed Call Logged",
            body = "$displayNumber • $summary"
        )

        // Automatically sync the live Exotel AI transcript + caller voice recording
        // at +35s and +90s while the Render server is still awake!
        if (config.backendBaseUrl.isNotBlank()) {
            LiveSyncJobService.scheduleAfterCall(context)
        }
    }

    companion object {
        private const val STATE_PREFS = "call_state_tracker"
        private const val KEY_LAST_STATE = "last_state"
        private const val KEY_LAST_NUMBER = "last_number"
        private const val KEY_WAS_RINGING = "was_ringing"
        private const val KEY_WAS_ANSWERED = "was_answered"
    }
}
