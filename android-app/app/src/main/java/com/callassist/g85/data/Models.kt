package com.callassist.g85.data

import java.util.UUID

enum class AssistantLanguage(val label: String, val speechLocale: String, val ttsLocale: String) {
    HINGLISH("Hindi + Hinglish", "hi-IN", "hi-IN"),
    HINDI("Sirf Hindi (हिंदी)", "hi-IN", "hi-IN"),
    ENGLISH("English (India)", "en-IN", "en-IN")
}

enum class AssistantMode(val label: String, val shortHint: String, val defaultInstruction: String) {
    BUSY(
        label = "Busy / Kaam me",
        shortHint = "Meeting ya kaam ke samay",
        defaultInstruction = "Main abhi kaam me busy hu. Caller se namaste bol kar unka naam, call karne ka karan, aur ye zaroori hai ya nahi pooch lo. Bata do ki main thodi der me call back karunga."
    ),
    DRIVING(
        label = "Driving / Safar me",
        shortHint = "Gaadi chalate samay safe mode",
        defaultInstruction = "Main abhi driving/safar me hu aur phone nahi utha sakta. Caller se unka message le lo aur bolo ki pahunchte hi call back karunga. Agar emergency hai to turant mark karo."
    ),
    UNREACHABLE(
        label = "Unreachable / Out of Network",
        shortHint = "Jab network na ho ya phone off ho",
        defaultInstruction = "Mera phone abhi unreachable ya network se bahar hai. Caller se vinamrata se message aur callback time pooch lo taaki network aate hi main unse sampark kar sakoon."
    ),
    SLEEPING(
        label = "Sleeping / Do Not Disturb",
        shortHint = "Raat me ya aaram ke samay",
        defaultInstruction = "Main abhi so raha hu. Agar koi emergency ho tabhi urgent note karo, warna unka message le kar batao ki subah call back karunga."
    ),
    CUSTOM(
        label = "Custom Instruction",
        shortHint = "Apna khud ka instruction likhein",
        defaultInstruction = "Main abhi available nahi hu. Caller ka naam aur message note kar lo aur politely bata do ki main jaldi call back karunga."
    )
}

data class AssistantConfig(
    val assistantEnabled: Boolean = true,
    val autoSmsEnabled: Boolean = false,
    val ownerName: String = "Sir/Ma'am",
    val activeMode: AssistantMode = AssistantMode.BUSY,
    val language: AssistantLanguage = AssistantLanguage.HINGLISH,
    val customInstruction: String = AssistantMode.BUSY.defaultInstruction,
    val autoSmsTemplate: String = "Namaste! Main {name} abhi busy/unreachable hu. Zaroori baat ho to apna message yahan likh dein ya is AI link par baat karein: {link}",
    val webAssistantLink: String = "",
    val geminiApiKey: String = "",
    val geminiModel: String = "",
    val backendBaseUrl: String = "",
    val virtualForwardNumber: String = "",
    val smsCooldownMinutes: Int = 10,
    val voiceAutoSpeak: Boolean = true
) {
    fun buildSmsText(): String {
        val linkPart = if (webAssistantLink.isNotBlank()) webAssistantLink.trim() else "(SMS reply karein)"
        return autoSmsTemplate
            .replace("{name}", ownerName.ifBlank { "aapka dost" })
            .replace("{link}", linkPart)
    }
}

enum class CallSource(val badge: String) {
    SIMULATOR("Demo AI Call"),
    MISSED_CALL("Missed Call"),
    AUTO_SMS("Auto-SMS Sent"),
    CLOUD_WEBHOOK("Cloud AI Call")
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isFromCaller: Boolean,
    val text: String,
    val timestampMillis: Long = System.currentTimeMillis()
)

data class CallRecord(
    val id: String = UUID.randomUUID().toString(),
    val callerName: String,
    val callerNumber: String,
    val source: CallSource,
    val summary: String,
    val transcript: String,
    val isUrgent: Boolean = false,
    val smsSent: Boolean = false,
    val audioPath: String = "",
    val hasRemoteAudio: Boolean = false,
    val durationSec: Int = 0,
    val timestampMillis: Long = System.currentTimeMillis()
)

data class ForwardingAction(
    val title: String,
    val subtitle: String,
    val codePrefix: String,
    val deactivateCode: String,
    val needsNumber: Boolean
)
