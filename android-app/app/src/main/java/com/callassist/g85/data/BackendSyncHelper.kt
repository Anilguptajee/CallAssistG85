package com.callassist.g85.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class SyncLogsResult(
    val ok: Boolean,
    val records: List<CallRecord> = emptyList(),
    val message: String
)

data class PushInstructionsResult(
    val ok: Boolean,
    val message: String
)

object BackendSyncHelper {

    suspend fun fetchLiveLogs(baseUrl: String): SyncLogsResult = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank() || !cleanBase.startsWith("http")) {
            return@withContext SyncLogsResult(false, message = "Sahi Backend URL dalein (https://...)")
        }

        try {
            val url = URL("$cleanBase/api/logs")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 25_000
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it)).use { r -> r.readText() } }.orEmpty()

            if (code !in 200..299) {
                return@withContext SyncLogsResult(false, message = "Server HTTP $code: ${body.take(120)}")
            }

            val arr = JSONObject(body).optJSONArray("logs")
                ?: return@withContext SyncLogsResult(true, emptyList(), "Abhi koi live call log nahi hai.")

            val records = mutableListOf<CallRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val ts = obj.optLong("timestamp", System.currentTimeMillis())
                val phone = obj.optString("caller_phone", "").ifBlank { "Unknown" }
                val id = obj.optString("id", "").ifBlank { "cloud_${ts}_$phone" }
                val sourceStr = obj.optString("source", "EXOTEL_LIVE_CALL")
                val source = if (sourceStr == "WEB_ASSIST") CallSource.SIMULATOR else CallSource.CLOUD_WEBHOOK

                records.add(
                    CallRecord(
                        id = id,
                        callerName = obj.optString("caller_name", phone).ifBlank { phone },
                        callerNumber = phone,
                        source = source,
                        summary = obj.optString("summary", ""),
                        transcript = obj.optString("transcript", ""),
                        isUrgent = obj.optBoolean("urgent", false),
                        smsSent = false,
                        timestampMillis = ts
                    )
                )
            }
            SyncLogsResult(true, records, "${records.size} live call log(s) mile.")
        } catch (e: Exception) {
            SyncLogsResult(false, message = "Sync failed: ${e.message ?: "Network error"}")
        }
    }

    suspend fun pushInstructions(baseUrl: String, config: AssistantConfig): PushInstructionsResult =
        withContext(Dispatchers.IO) {
            val cleanBase = baseUrl.trim().trimEnd('/')
            if (cleanBase.isBlank() || !cleanBase.startsWith("http")) {
                return@withContext PushInstructionsResult(false, "Sahi Backend URL dalein (https://...)")
            }

            val langCode = when (config.language) {
                AssistantLanguage.HINDI -> "hindi"
                AssistantLanguage.ENGLISH -> "english"
                AssistantLanguage.HINGLISH -> "hinglish"
            }

            try {
                val url = URL("$cleanBase/api/instructions")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 25_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }

                val payload = JSONObject()
                    .put("owner_name", config.ownerName.ifBlank { "Anil" })
                    .put("language", langCode)
                    .put("instruction", config.customInstruction)

                OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }

                val code = conn.responseCode
                if (code in 200..299) {
                    PushInstructionsResult(true, "SUCCESS: Live AI instructions update ho gaye!")
                } else {
                    val body = conn.errorStream?.let { BufferedReader(InputStreamReader(it)).use { r -> r.readText() } }.orEmpty()
                    PushInstructionsResult(false, "HTTP $code: ${body.take(120)}")
                }
            } catch (e: Exception) {
                PushInstructionsResult(false, "Update failed: ${e.message ?: "Network error"}")
            }
        }
}
