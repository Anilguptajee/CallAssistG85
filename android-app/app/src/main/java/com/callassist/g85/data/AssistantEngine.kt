package com.callassist.g85.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class AssistantReplyResult(
    val replyText: String,
    val usedGemini: Boolean,
    val modelUsed: String = "",
    val errorDetail: String? = null,
    val isUrgent: Boolean
)

data class GeminiTestResult(
    val ok: Boolean,
    val message: String,
    val detectedModel: String = ""
)

/**
 * Dual-mode AI Engine:
 * 1) Free Gemini API mode (supports both AQ. auth keys and AIza keys via x-goog-api-key header,
 *    with automatic live Flash model discovery)
 * 2) 100% offline/free smart Hindi-Hinglish local assistant (default fallback)
 */
object AssistantEngine {

    private var cachedAutoModel: String? = null

    private val urgentKeywords = listOf(
        "urgent", "emergency", "hospital", "doctor", "accident", "police",
        "jaldi", "turant", "paise", "payment", "otp", "important", "serious",
        "अर्जेंट", "इमरजेंसी", "जल्दी", "जरूरी", "अस्पताल", "तुरंत"
    )

    fun buildGreeting(config: AssistantConfig): String {
        val owner = config.ownerName.ifBlank { "unhe" }
        return when (config.language) {
            AssistantLanguage.HINDI ->
                "नमस्ते! मैं $owner का कॉल असिस्टेंट बोल रहा हूँ। वह अभी उपलब्ध नहीं हैं। कृपया अपना नाम और संदेश बताएं, मैं उन तक पहुँचा दूँगा।"
            AssistantLanguage.ENGLISH ->
                "Hello! I am $owner's call assistant. They are currently unavailable. Please tell me your name and message, and I will make sure they get it."
            AssistantLanguage.HINGLISH ->
                "Namaste! Main $owner ka Call Assistant bol raha hu. Wo abhi available nahi hain. Kripya apna naam aur call karne ka karan bata dein, main turant unhe message de dunga."
        }
    }

    fun detectUrgency(text: String): Boolean {
        val lower = text.lowercase()
        return urgentKeywords.any { lower.contains(it) }
    }

    suspend fun testGeminiConnection(apiKey: String, preferredModel: String): GeminiTestResult {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return GeminiTestResult(false, "Pehle Gemini API key paste karein.")
        }
        return withContext(Dispatchers.IO) {
            val (model, discoverErr) = resolveModel(cleanKey, preferredModel, forceRefresh = true)
            if (model == null) {
                return@withContext GeminiTestResult(
                    ok = false,
                    message = discoverErr ?: "Koi active Gemini model nahi mila."
                )
            }

            val payload = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", "Reply with just: OK"))
                        )
                    )
                )
                .put("generationConfig", JSONObject().put("maxOutputTokens", 16))

            val (reply, err) = callGenerateContent(cleanKey, model, payload)
            if (!reply.isNullOrBlank()) {
                GeminiTestResult(
                    ok = true,
                    message = "Connected! Active model: $model",
                    detectedModel = model
                )
            } else {
                GeminiTestResult(
                    ok = false,
                    message = "Model '$model' failed: ${err ?: "Unknown error"}"
                )
            }
        }
    }

    suspend fun generateReply(
        config: AssistantConfig,
        history: List<ChatMessage>,
        latestCallerMessage: String
    ): AssistantReplyResult {
        val urgent = detectUrgency(latestCallerMessage)
        val cleanKey = config.geminiApiKey.trim()

        if (cleanKey.isNotBlank()) {
            val (geminiReply, modelUsed, errorDetail) = tryGeminiApi(
                apiKey = cleanKey,
                preferredModel = config.geminiModel,
                config = config,
                history = history,
                latestCallerMessage = latestCallerMessage
            )
            if (!geminiReply.isNullOrBlank()) {
                return AssistantReplyResult(
                    replyText = geminiReply,
                    usedGemini = true,
                    modelUsed = modelUsed,
                    isUrgent = urgent || detectUrgency(geminiReply)
                )
            }
            val localReply = generateLocalHinglishReply(config, history, latestCallerMessage, urgent)
            return AssistantReplyResult(
                replyText = localReply,
                usedGemini = false,
                errorDetail = errorDetail,
                isUrgent = urgent
            )
        }

        val localReply = generateLocalHinglishReply(config, history, latestCallerMessage, urgent)
        return AssistantReplyResult(
            replyText = localReply,
            usedGemini = false,
            isUrgent = urgent
        )
    }

    private suspend fun tryGeminiApi(
        apiKey: String,
        preferredModel: String,
        config: AssistantConfig,
        history: List<ChatMessage>,
        latestCallerMessage: String
    ): Triple<String?, String, String?> = withContext(Dispatchers.IO) {
        val (model, discoverErr) = resolveModel(apiKey, preferredModel, forceRefresh = false)
        if (model == null) {
            return@withContext Triple(null, "", discoverErr ?: "No Gemini model available")
        }

        val langRule = when (config.language) {
            AssistantLanguage.HINDI -> "Reply ONLY in polite natural Hindi (Devanagari script)."
            AssistantLanguage.ENGLISH -> "Reply in polite, concise Indian English."
            AssistantLanguage.HINGLISH -> "Reply in friendly, natural Hinglish (Hindi written in English letters, simple & short like a real Indian phone assistant)."
        }

        val systemPrompt = buildString {
            appendLine("You are the personal phone call assistant for ${config.ownerName.ifBlank { "the owner" }}.")
            appendLine("Current status: ${config.activeMode.label}.")
            appendLine("Owner's instructions (follow strictly): ${config.customInstruction}")
            appendLine(langRule)
            appendLine("Keep responses short (1 to 3 sentences), suitable to be spoken aloud on a phone call.")
            appendLine("Ask for caller's name, purpose, and callback time if not already given.")
            appendLine("Never invent promises or share private information.")
        }

        val contents = JSONArray()
        history.takeLast(8).forEach { msg ->
            val role = if (msg.isFromCaller) "user" else "model"
            contents.put(
                JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", msg.text)))
            )
        }
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", latestCallerMessage)))
        )

        val payload = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            )
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.6)
                    .put("maxOutputTokens", 180)
            )

        val (reply, err) = callGenerateContent(apiKey, model, payload)
        if (reply == null) {
            // Clear cached model so next attempt can re-discover if a model was deprecated
            if (preferredModel.isBlank()) cachedAutoModel = null
        }
        Triple(reply, model, err)
    }

    private fun resolveModel(
        apiKey: String,
        preferredModel: String,
        forceRefresh: Boolean
    ): Pair<String?, String?> {
        val cleanPref = preferredModel.trim().removePrefix("models/")
        if (cleanPref.isNotBlank()) return cleanPref to null
        if (!forceRefresh && !cachedAutoModel.isNullOrBlank()) return cachedAutoModel to null

        return try {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("x-goog-api-key", apiKey)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it)).use { r -> r.readText() } }.orEmpty()

            if (code !in 200..299) {
                val msg = extractApiError(body)
                return null to "HTTP $code: $msg"
            }

            val models = JSONObject(body).optJSONArray("models") ?: return null to "Models list empty"
            val candidates = mutableListOf<String>()
            for (i in 0 until models.length()) {
                val m = models.getJSONObject(i)
                val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                var supportsGen = false
                for (j in 0 until methods.length()) {
                    if (methods.optString(j) == "generateContent") {
                        supportsGen = true
                        break
                    }
                }
                if (!supportsGen) continue
                val name = m.optString("name").removePrefix("models/")
                val lower = name.lowercase()
                if (lower.startsWith("gemini-") &&
                    !lower.contains("embedding") &&
                    !lower.contains("tts") &&
                    !lower.contains("image") &&
                    !lower.contains("audio") &&
                    !lower.contains("live") &&
                    !lower.contains("vision")
                ) {
                    candidates.add(name)
                }
            }

            if (candidates.isEmpty()) return null to "No generateContent Gemini model found for this key."

            val chosen = candidates.firstOrNull { it.contains("flash-lite") && !it.contains("exp") }
                ?: candidates.firstOrNull { it.contains("flash") && !it.contains("exp") && !it.contains("preview") && !it.contains("8b") }
                ?: candidates.firstOrNull { it.contains("flash") && !it.contains("exp") }
                ?: candidates.first()

            cachedAutoModel = chosen
            chosen to null
        } catch (e: Exception) {
            null to (e.message ?: "Network error while checking Gemini models")
        }
    }

    private fun callGenerateContent(
        apiKey: String,
        model: String,
        payload: JSONObject
    ): Pair<String?, String?> {
        return try {
            val cleanModel = model.removePrefix("models/")
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-goog-api-key", apiKey)
            }

            OutputStreamWriter(conn.outputStream).use { writer ->
                writer.write(payload.toString())
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it)).use { r -> r.readText() } }.orEmpty()

            if (code !in 200..299) {
                return null to "HTTP $code: ${extractApiError(body)}"
            }

            val json = JSONObject(body)
            val candidates = json.optJSONArray("candidates") ?: return null to "Empty AI response"
            if (candidates.length() == 0) return null to "No AI candidate returned"
            val parts = candidates.getJSONObject(0)
                .optJSONObject("content")
                ?.optJSONArray("parts") ?: return null to "Empty content parts"
            if (parts.length() == 0) return null to "No text part"
            parts.getJSONObject(0).optString("text").trim() to null
        } catch (e: Exception) {
            null to (e.message ?: "Network error")
        }
    }

    private fun extractApiError(body: String): String {
        return try {
            val errObj = JSONObject(body).optJSONObject("error")
            errObj?.optString("message")?.take(160).orEmpty().ifBlank { body.take(160) }
        } catch (_: Exception) {
            body.take(160).ifBlank { "Unknown error" }
        }
    }

    private fun generateLocalHinglishReply(
        config: AssistantConfig,
        history: List<ChatMessage>,
        text: String,
        urgent: Boolean
    ): String {
        val lower = text.lowercase()
        val callerTurns = history.count { it.isFromCaller } + 1
        val owner = config.ownerName.ifBlank { "unhe" }
        val modeHint = when (config.activeMode) {
            AssistantMode.BUSY -> "abhi kaam me busy hain"
            AssistantMode.DRIVING -> "abhi driving kar rahe hain"
            AssistantMode.UNREACHABLE -> "abhi unreachable / out of network hain"
            AssistantMode.SLEEPING -> "abhi aaram kar rahe hain"
            AssistantMode.CUSTOM -> "abhi available nahi hain"
        }

        if (urgent) {
            return when (config.language) {
                AssistantLanguage.HINDI ->
                    "समझ गया, यह ज़रूरी है। मैं इसे URGENT मार्क करके तुरंत $owner को नोटिफिकेशन भेज रहा हूँ। कृपया अपना नाम और छोटा संदेश बता दें।"
                AssistantLanguage.ENGLISH ->
                    "Understood, this sounds urgent. I am marking this call as URGENT and notifying $owner immediately. Please confirm your name and quick details."
                AssistantLanguage.HINGLISH ->
                    "Samajh gaya, ye URGENT hai! Maine ise high-priority mark kar diya hai aur $owner ko turant alert bhej raha hu. Kripya apna naam aur short message confirm kar dein."
            }
        }

        if (lower.contains("kahan") || lower.contains("where") || lower.contains("kab") || lower.contains("when")) {
            return when (config.language) {
                AssistantLanguage.HINDI ->
                    "$owner $modeHint। उन्होंने निर्देश दिया है: \"${config.customInstruction.take(120)}\"। क्या मैं आपका संदेश लिख लूँ?"
                AssistantLanguage.ENGLISH ->
                    "$owner is currently unavailable. Their instruction says: \"${config.customInstruction.take(120)}\". Would you like me to note a message?"
                AssistantLanguage.HINGLISH ->
                    "$owner $modeHint. Unka instruction hai: \"${config.customInstruction.take(110)}\". Kya main aapka message aur callback time note kar loon?"
            }
        }

        if (lower.contains("bye") || lower.contains("thank") || lower.contains("dhanyawad") || lower.contains("shukriya") || (lower.contains("ok") && callerTurns >= 2)) {
            return when (config.language) {
                AssistantLanguage.HINDI ->
                    "धन्यवाद! आपका पूरा संदेश सेव हो गया है। $owner उपलब्ध होते ही आपको कॉल बैक करेंगे। आपका दिन शुभ हो!"
                AssistantLanguage.ENGLISH ->
                    "Thank you! Your message has been saved. $owner will call you back as soon as they are available. Have a nice day!"
                AssistantLanguage.HINGLISH ->
                    "Dhanyawad! Aapka message maine save kar liya hai. $owner free hote hi aapko call back karenge. Aapka din shubh ho!"
            }
        }

        if (callerTurns == 1) {
            return when (config.language) {
                AssistantLanguage.HINDI ->
                    "जी, नोट कर लिया। क्या यह कॉल ज़्यादा ज़रूरी है? और $owner आपको किस समय कॉल बैक करें?"
                AssistantLanguage.ENGLISH ->
                    "Got it, thank you. Is this urgent, and what would be a good time for $owner to call you back?"
                AssistantLanguage.HINGLISH ->
                    "Ji, note kar liya. Kya ye matter urgent hai? Aur $owner aapko kis time call back karein?"
            }
        }

        return when (config.language) {
            AssistantLanguage.HINDI ->
                "ठीक है, मैंने आपका संदेश \"$owner\" के लिए सेव कर दिया है। कोई और जानकारी देनी हो तो बताएं, वरना 'Save Summary' दबाएं।"
            AssistantLanguage.ENGLISH ->
                "Okay, I have saved your details for $owner. Let me know if you want to add anything else, otherwise we can wrap up."
            AssistantLanguage.HINGLISH ->
                "Theek hai, maine poori jankari $owner ke liye note kar li hai. Kuch aur batana ho to boliye, warna main summary save kar deta hu."
        }
    }

    fun buildSummary(history: List<ChatMessage>): String {
        val callerLines = history.filter { it.isFromCaller }.map { it.text.trim() }.filter { it.isNotEmpty() }
        if (callerLines.isEmpty()) return "Koi caller message record nahi hua."
        val combined = callerLines.joinToString(" | ")
        val prefix = if (detectUrgency(combined)) "[URGENT] " else ""
        return prefix + if (combined.length > 180) combined.take(180) + "..." else combined
    }

    fun formatTranscript(history: List<ChatMessage>): String {
        return history.joinToString("\n") { msg ->
            val speaker = if (msg.isFromCaller) "Caller" else "AI Assistant"
            "$speaker: ${msg.text}"
        }
    }
}
