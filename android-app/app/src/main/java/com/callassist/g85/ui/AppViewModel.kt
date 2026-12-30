package com.callassist.g85.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.callassist.g85.data.AssistantConfig
import com.callassist.g85.data.AssistantEngine
import com.callassist.g85.data.AssistantMode
import com.callassist.g85.data.BackendSyncHelper
import com.callassist.g85.data.CallRecord
import com.callassist.g85.data.CallSource
import com.callassist.g85.data.ChatMessage
import com.callassist.g85.data.PrefsStore
import com.callassist.g85.service.NotificationHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SimulatorState(
    val messages: List<ChatMessage> = emptyList(),
    val isThinking: Boolean = false,
    val lastEngineLabel: String = "Free Local Hinglish AI",
    val lastGeminiError: String? = null,
    val urgentDetected: Boolean = false,
    val callerLabel: String = "Demo Caller"
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val store = PrefsStore(application)

    private val _config = MutableStateFlow(store.loadConfig())
    val config: StateFlow<AssistantConfig> = _config.asStateFlow()

    private val _records = MutableStateFlow(store.loadCallRecords())
    val records: StateFlow<List<CallRecord>> = _records.asStateFlow()

    private val _simulator = MutableStateFlow(SimulatorState())
    val simulator: StateFlow<SimulatorState> = _simulator.asStateFlow()

    private val _geminiTestStatus = MutableStateFlow<String?>(null)
    val geminiTestStatus: StateFlow<String?> = _geminiTestStatus.asStateFlow()

    private val _isTestingGemini = MutableStateFlow(false)
    val isTestingGemini: StateFlow<Boolean> = _isTestingGemini.asStateFlow()

    private val _cloudSyncStatus = MutableStateFlow<String?>(null)
    val cloudSyncStatus: StateFlow<String?> = _cloudSyncStatus.asStateFlow()

    private val _isCloudSyncing = MutableStateFlow(false)
    val isCloudSyncing: StateFlow<Boolean> = _isCloudSyncing.asStateFlow()

    private val _pushInstructionStatus = MutableStateFlow<String?>(null)
    val pushInstructionStatus: StateFlow<String?> = _pushInstructionStatus.asStateFlow()

    private val _isPushingInstructions = MutableStateFlow(false)
    val isPushingInstructions: StateFlow<Boolean> = _isPushingInstructions.asStateFlow()

    private var lastAutoSyncMillis = 0L

    init {
        resetSimulator()
        syncLiveCalls(silent = true)
    }

    fun autoSyncIfNeeded() {
        val now = System.currentTimeMillis()
        if (now - lastAutoSyncMillis >= 20_000L && _config.value.backendBaseUrl.isNotBlank()) {
            syncLiveCalls(silent = true)
        }
    }

    fun syncLiveCalls(silent: Boolean = false) {
        if (_isCloudSyncing.value) return
        lastAutoSyncMillis = System.currentTimeMillis()
        _isCloudSyncing.value = true
        if (!silent) {
            _cloudSyncStatus.value = "Live Exotel calls + voice sync ho rahi hain..."
        }
        viewModelScope.launch {
            val (res, added) = BackendSyncHelper.syncAndCacheAll(getApplication(), store)
            _isCloudSyncing.value = false
            if (res.ok) {
                _records.value = store.loadCallRecords()
                if (!silent || added.isNotEmpty()) {
                    _cloudSyncStatus.value = if (added.isNotEmpty()) {
                        "SUCCESS: ${added.size} nayi live call(s) + voice Inbox me save ho gayi!"
                    } else {
                        "SUCCESS: Inbox up-to-date hai (${res.records.size} server log)."
                    }
                }
                if (added.isNotEmpty()) {
                    val newest = added.first()
                    val voiceTag = if (newest.audioPath.isNotBlank()) " [Voice Saved]" else ""
                    NotificationHelper.showCallAlert(
                        context = getApplication(),
                        title = "${added.size} New Live AI Call(s)$voiceTag",
                        body = "${newest.callerName}: ${newest.summary}",
                        urgent = newest.isUrgent
                    )
                }
            } else if (!silent) {
                _cloudSyncStatus.value = "ERROR: ${res.message}"
            }
        }
    }

    fun pushInstructionsToLiveServer() {
        if (_isPushingInstructions.value) return
        _isPushingInstructions.value = true
        _pushInstructionStatus.value = "Live AI server update ho raha hai..."
        viewModelScope.launch {
            val res = BackendSyncHelper.pushInstructions(_config.value.backendBaseUrl, _config.value)
            _isPushingInstructions.value = false
            _pushInstructionStatus.value = if (res.ok) res.message else "ERROR: ${res.message}"
        }
    }

    fun testGeminiKey() {
        if (_isTestingGemini.value) return
        _isTestingGemini.value = true
        _geminiTestStatus.value = "Gemini API check kar rahe hain..."
        viewModelScope.launch {
            val res = AssistantEngine.testGeminiConnection(
                apiKey = _config.value.geminiApiKey,
                preferredModel = _config.value.geminiModel
            )
            _isTestingGemini.value = false
            _geminiTestStatus.value = if (res.ok) {
                "SUCCESS: ${res.message}"
            } else {
                "ERROR: ${res.message}"
            }
        }
    }

    fun updateConfig(transform: (AssistantConfig) -> AssistantConfig) {
        val next = transform(_config.value)
        _config.value = next
        store.saveConfig(next)
    }

    fun selectMode(mode: AssistantMode) {
        updateConfig { current ->
            val newInstruction = if (mode == AssistantMode.CUSTOM) {
                current.customInstruction
            } else {
                mode.defaultInstruction
            }
            current.copy(activeMode = mode, customInstruction = newInstruction)
        }
    }

    fun refreshRecords() {
        _records.value = store.loadCallRecords()
    }

    fun deleteRecord(id: String) {
        store.deleteCallRecord(id)
        _records.value = store.loadCallRecords()
    }

    fun clearAllRecords() {
        store.clearCallRecords()
        _records.value = emptyList()
    }

    fun resetSimulator(): String {
        val greeting = AssistantEngine.buildGreeting(_config.value)
        _simulator.value = SimulatorState(
            messages = listOf(ChatMessage(isFromCaller = false, text = greeting)),
            isThinking = false,
            lastEngineLabel = if (_config.value.geminiApiKey.isNotBlank()) "Gemini Free API" else "Free Local Hinglish AI",
            urgentDetected = false
        )
        return greeting
    }

    fun sendSimulatedCallerMessage(text: String, onAiReply: (String) -> Unit = {}) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _simulator.value.isThinking) return

        val callerMsg = ChatMessage(isFromCaller = true, text = trimmed)
        val historyBefore = _simulator.value.messages

        _simulator.update {
            it.copy(
                messages = it.messages + callerMsg,
                isThinking = true
            )
        }

        viewModelScope.launch {
            val result = AssistantEngine.generateReply(
                config = _config.value,
                history = historyBefore,
                latestCallerMessage = trimmed
            )
            val aiMsg = ChatMessage(isFromCaller = false, text = result.replyText)
            _simulator.update {
                it.copy(
                    messages = it.messages + aiMsg,
                    isThinking = false,
                    lastEngineLabel = if (result.usedGemini) {
                        "Gemini Free API (${result.modelUsed})"
                    } else {
                        "Free Local Hinglish AI"
                    },
                    lastGeminiError = result.errorDetail,
                    urgentDetected = it.urgentDetected || result.isUrgent
                )
            }
            onAiReply(result.replyText)
        }
    }

    fun saveSimulatorCallToInbox(callerName: String = "Demo Caller", callerNumber: String = "+91 98765 00000") {
        val state = _simulator.value
        val summary = AssistantEngine.buildSummary(state.messages)
        val transcript = AssistantEngine.formatTranscript(state.messages)
        val urgent = state.urgentDetected || AssistantEngine.detectUrgency(transcript)

        val record = CallRecord(
            callerName = callerName.ifBlank { "Demo Caller" },
            callerNumber = callerNumber,
            source = CallSource.SIMULATOR,
            summary = summary,
            transcript = transcript,
            isUrgent = urgent,
            smsSent = false
        )
        store.addCallRecord(record)
        _records.value = store.loadCallRecords()

        NotificationHelper.showCallAlert(
            context = getApplication(),
            title = "AI Demo Call Summary",
            body = "$callerName: $summary",
            urgent = urgent
        )
    }
}
