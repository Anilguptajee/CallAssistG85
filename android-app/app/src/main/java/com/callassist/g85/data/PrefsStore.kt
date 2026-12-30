package com.callassist.g85.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class PrefsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadConfig(): AssistantConfig {
        val modeName = prefs.getString(KEY_MODE, AssistantMode.BUSY.name)
        val langName = prefs.getString(KEY_LANGUAGE, AssistantLanguage.HINGLISH.name)
        val mode = AssistantMode.entries.find { it.name == modeName } ?: AssistantMode.BUSY
        val lang = AssistantLanguage.entries.find { it.name == langName } ?: AssistantLanguage.HINGLISH

        return AssistantConfig(
            assistantEnabled = prefs.getBoolean(KEY_ENABLED, true),
            autoSmsEnabled = prefs.getBoolean(KEY_AUTO_SMS, false),
            ownerName = prefs.getString(KEY_OWNER_NAME, "Aapka naam") ?: "Aapka naam",
            activeMode = mode,
            language = lang,
            customInstruction = prefs.getString(KEY_INSTRUCTION, mode.defaultInstruction)
                ?: mode.defaultInstruction,
            autoSmsTemplate = prefs.getString(
                KEY_SMS_TEMPLATE,
                "Namaste! Main {name} abhi busy/unreachable hu. Zaroori baat ho to SMS reply karein ya is AI link par apna message chhodein: {link}"
            ) ?: "",
            webAssistantLink = prefs.getString(KEY_WEB_LINK, "") ?: "",
            geminiApiKey = prefs.getString(KEY_GEMINI_KEY, "") ?: "",
            geminiModel = prefs.getString(KEY_GEMINI_MODEL, "") ?: "",
            backendBaseUrl = prefs.getString(KEY_BACKEND_URL, DEFAULT_BACKEND_URL) ?: DEFAULT_BACKEND_URL,
            virtualForwardNumber = prefs.getString(KEY_VIRTUAL_NUM, "08040270527") ?: "08040270527",
            smsCooldownMinutes = prefs.getInt(KEY_SMS_COOLDOWN, 10),
            voiceAutoSpeak = prefs.getBoolean(KEY_AUTO_SPEAK, true)
        )
    }

    fun saveConfig(config: AssistantConfig) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, config.assistantEnabled)
            .putBoolean(KEY_AUTO_SMS, config.autoSmsEnabled)
            .putString(KEY_OWNER_NAME, config.ownerName)
            .putString(KEY_MODE, config.activeMode.name)
            .putString(KEY_LANGUAGE, config.language.name)
            .putString(KEY_INSTRUCTION, config.customInstruction)
            .putString(KEY_SMS_TEMPLATE, config.autoSmsTemplate)
            .putString(KEY_WEB_LINK, config.webAssistantLink)
            .putString(KEY_GEMINI_KEY, config.geminiApiKey)
            .putString(KEY_GEMINI_MODEL, config.geminiModel)
            .putString(KEY_BACKEND_URL, config.backendBaseUrl)
            .putString(KEY_VIRTUAL_NUM, config.virtualForwardNumber)
            .putInt(KEY_SMS_COOLDOWN, config.smsCooldownMinutes)
            .putBoolean(KEY_AUTO_SPEAK, config.voiceAutoSpeak)
            .apply()
    }

    fun loadCallRecords(): List<CallRecord> {
        val raw = prefs.getString(KEY_RECORDS, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<CallRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val sourceName = obj.optString("source", CallSource.MISSED_CALL.name)
                val source = CallSource.entries.find { it.name == sourceName } ?: CallSource.MISSED_CALL
                list.add(
                    CallRecord(
                        id = obj.optString("id"),
                        callerName = obj.optString("callerName", "Unknown Caller"),
                        callerNumber = obj.optString("callerNumber", "Unknown"),
                        source = source,
                        summary = obj.optString("summary", ""),
                        transcript = obj.optString("transcript", ""),
                        isUrgent = obj.optBoolean("isUrgent", false),
                        smsSent = obj.optBoolean("smsSent", false),
                        audioPath = obj.optString("audioPath", ""),
                        hasRemoteAudio = obj.optBoolean("hasRemoteAudio", false),
                        durationSec = obj.optInt("durationSec", 0),
                        timestampMillis = obj.optLong("timestampMillis", System.currentTimeMillis())
                    )
                )
            }
            list.sortedByDescending { it.timestampMillis }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addCallRecord(record: CallRecord) {
        val updated = (listOf(record) + loadCallRecords()).take(100)
        saveCallRecords(updated)
    }

    fun deleteCallRecord(id: String) {
        val updated = loadCallRecords().filterNot { it.id == id }
        saveCallRecords(updated)
    }

    fun clearCallRecords() {
        saveCallRecords(emptyList())
    }

    fun mergeCallRecords(incoming: List<CallRecord>): Int {
        return mergeCallRecordsReturningNew(incoming).size
    }

    fun mergeCallRecordsReturningNew(incoming: List<CallRecord>): List<CallRecord> {
        val existing = loadCallRecords()
        val existingById = existing.associateBy { it.id }
        val newOnes = mutableListOf<CallRecord>()
        var changed = false

        val updatedExisting = existing.toMutableList()
        incoming.forEach { rec ->
            val old = existingById[rec.id]
            if (old == null) {
                newOnes.add(rec)
                changed = true
            } else if (old.audioPath.isBlank() && rec.audioPath.isNotBlank()) {
                val idx = updatedExisting.indexOfFirst { it.id == rec.id }
                if (idx >= 0) {
                    updatedExisting[idx] = old.copy(
                        audioPath = rec.audioPath,
                        hasRemoteAudio = old.hasRemoteAudio || rec.hasRemoteAudio,
                        durationSec = if (rec.durationSec > 0) rec.durationSec else old.durationSec
                    )
                    changed = true
                }
            }
        }
        if (!changed) return emptyList()
        val merged = (newOnes + updatedExisting).sortedByDescending { it.timestampMillis }.take(100)
        saveCallRecords(merged)
        return newOnes
    }

    fun updateRecordAudioPath(id: String, audioPath: String) {
        val updated = loadCallRecords().map { rec ->
            if (rec.id == id) rec.copy(audioPath = audioPath) else rec
        }
        saveCallRecords(updated)
    }

    private fun saveCallRecords(records: List<CallRecord>) {
        val arr = JSONArray()
        records.forEach { rec ->
            val obj = JSONObject()
                .put("id", rec.id)
                .put("callerName", rec.callerName)
                .put("callerNumber", rec.callerNumber)
                .put("source", rec.source.name)
                .put("summary", rec.summary)
                .put("transcript", rec.transcript)
                .put("isUrgent", rec.isUrgent)
                .put("smsSent", rec.smsSent)
                .put("audioPath", rec.audioPath)
                .put("hasRemoteAudio", rec.hasRemoteAudio)
                .put("durationSec", rec.durationSec)
                .put("timestampMillis", rec.timestampMillis)
            arr.put(obj)
        }
        prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }

    fun canSendSmsTo(number: String, cooldownMinutes: Int): Boolean {
        val normalized = number.filter { it.isDigit() }.takeLast(10)
        if (normalized.length < 10) return false
        val lastSentMap = JSONObject(prefs.getString(KEY_SMS_COOLDOWN_MAP, "{}") ?: "{}")
        val lastTime = lastSentMap.optLong(normalized, 0L)
        val cooldownMs = cooldownMinutes.coerceAtLeast(1) * 60_000L
        return (System.currentTimeMillis() - lastTime) >= cooldownMs
    }

    fun markSmsSentTo(number: String) {
        val normalized = number.filter { it.isDigit() }.takeLast(10)
        if (normalized.length < 10) return
        val lastSentMap = try {
            JSONObject(prefs.getString(KEY_SMS_COOLDOWN_MAP, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        lastSentMap.put(normalized, System.currentTimeMillis())
        prefs.edit().putString(KEY_SMS_COOLDOWN_MAP, lastSentMap.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "call_assist_g85_prefs"
        private const val DEFAULT_BACKEND_URL = "https://callassist-g85-backend.onrender.com"
        private const val KEY_ENABLED = "assistant_enabled"
        private const val KEY_AUTO_SMS = "auto_sms_enabled"
        private const val KEY_OWNER_NAME = "owner_name"
        private const val KEY_MODE = "active_mode"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_INSTRUCTION = "custom_instruction"
        private const val KEY_SMS_TEMPLATE = "sms_template"
        private const val KEY_WEB_LINK = "web_link"
        private const val KEY_GEMINI_KEY = "gemini_api_key"
        private const val KEY_GEMINI_MODEL = "gemini_model"
        private const val KEY_BACKEND_URL = "backend_base_url"
        private const val KEY_VIRTUAL_NUM = "virtual_forward_number"
        private const val KEY_SMS_COOLDOWN = "sms_cooldown_minutes"
        private const val KEY_AUTO_SPEAK = "voice_auto_speak"
        private const val KEY_RECORDS = "call_records"
        private const val KEY_SMS_COOLDOWN_MAP = "sms_cooldown_map"
    }
}
