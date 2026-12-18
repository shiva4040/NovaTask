package com.novatask.api.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.novatask.api.data.AppSettings
import com.novatask.api.data.ChatSession
import com.novatask.api.data.ChatSessionStore
import com.novatask.api.data.NovaApiClient
import com.novatask.api.data.PlanPreview
import com.novatask.api.data.ReActTurn
import com.novatask.api.data.SavedWorkflow
import com.novatask.api.data.SettingsStore
import com.novatask.api.data.TaskDto
import com.novatask.api.data.WorkflowStore
import com.novatask.api.service.NovaAccessibilityService
import com.novatask.api.service.NovaAgentRunner
import com.novatask.api.service.NovaBusEvent
import com.novatask.api.voice.NovaVoiceManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NovaChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val stepTag: String? = null
)

data class NovaUiState(
    val settings: AppSettings = AppSettings(),
    val connectionStatus: String = "Not tested",
    val isConnected: Boolean = false,
    val tasks: List<TaskDto> = emptyList(),
    val savedWorkflows: List<SavedWorkflow> = emptyList(),
    val chatSessions: List<ChatSession> = emptyList(),
    val currentSessionId: String = "${System.nanoTime()}",
    val chatMessages: List<NovaChatMessage> = emptyList(),
    val voiceModeActive: Boolean = false,
    val isMuted: Boolean = false,
    val isListening: Boolean = false,
    val liveTranscript: String = "",
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val planPreview: PlanPreview? = null,
    val isAgentRunning: Boolean = false,
    val agentGoal: String = "",
    val agentTurns: List<ReActTurn> = emptyList()
)

class NovaViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)
    private val workflowStore = WorkflowStore(app)
    private val chatSessionStore = ChatSessionStore(app)
    private val api = NovaApiClient()
    private val runner = NovaAgentRunner.get(app)
    private val voice = runner.voice
    private var agentJob: Job? = null

    private val initialSessions = chatSessionStore.loadAll()

    private val _state = MutableStateFlow(
        NovaUiState(
            settings = store.load(),
            savedWorkflows = workflowStore.loadAll(),
            chatSessions = initialSessions,
            currentSessionId = "${System.nanoTime()}",
            chatMessages = emptyList()
        )
    )
    val state: StateFlow<NovaUiState> = _state.asStateFlow()

    init {
        val loaded = store.load()
        _state.update {
            it.copy(
                settings = loaded,
                isConnected = loaded.directMode && (loaded.geminiApiKey.isNotBlank() || loaded.openAiApiKey.isNotBlank()),
                connectionStatus = when {
                    loaded.directMode && loaded.aiProvider == "gemini" && loaded.geminiApiKey.isNotBlank() ->
                        "Direct Gemini • ${loaded.geminiModel}"
                    loaded.directMode && loaded.aiProvider != "gemini" && loaded.openAiApiKey.isNotBlank() ->
                        "Direct ${loaded.aiProvider.uppercase()} • ${loaded.openAiModel}"
                    loaded.directMode -> "Add API Key in Settings"
                    else -> "Backend mode • tap Refresh"
                }
            )
        }
        if (!loaded.directMode && loaded.backendUrl.isNotBlank()) {
            refreshTasks()
        }
        viewModelScope.launch {
            runner.isRunning.collect { running ->
                _state.update { it.copy(isAgentRunning = running) }
            }
        }
        viewModelScope.launch {
            runner.isMuted.collect { muted ->
                _state.update { it.copy(isMuted = muted) }
            }
        }
        viewModelScope.launch {
            runner.events.collect { ev ->
                when (ev) {
                    is NovaBusEvent.ChatAdded -> _state.update { state ->
                        val msgs = if (state.currentSessionId == ev.sessionId) {
                            state.chatMessages + ev.message
                        } else {
                            state.chatMessages
                        }
                        state.copy(chatMessages = msgs, chatSessions = ev.sessions)
                    }
                    is NovaBusEvent.TurnsUpdated -> _state.update {
                        it.copy(agentGoal = ev.goal, agentTurns = ev.turns)
                    }
                    is NovaBusEvent.WorkflowsUpdated -> _state.update {
                        it.copy(savedWorkflows = ev.workflows)
                    }
                    is NovaBusEvent.StatusNote -> _state.update {
                        it.copy(statusMessage = ev.text)
                    }
                }
            }
        }
    }

    private fun appendChat(isUser: Boolean, text: String, stepTag: String? = null) {
        if (text.isBlank()) return
        val newMsg = NovaChatMessage(
            id = "${System.nanoTime()}",
            isUser = isUser,
            text = text,
            stepTag = stepTag
        )
        val updatedMessages = _state.value.chatMessages + newMsg
        val firstUserTitle = updatedMessages.firstOrNull { it.isUser }?.text
            ?.trim()?.take(42)?.ifBlank { "New Chat" } ?: "New Chat"
        val session = ChatSession(
            id = _state.value.currentSessionId,
            title = firstUserTitle,
            updatedAt = System.currentTimeMillis(),
            messages = updatedMessages
        )
        val updatedSessions = chatSessionStore.upsertSession(session)
        _state.update {
            it.copy(
                chatMessages = updatedMessages,
                chatSessions = updatedSessions
            )
        }
    }

    fun newChat() {
        val freshId = "${System.nanoTime()}"
        runner.currentSessionId = freshId
        _state.update {
            it.copy(
                currentSessionId = freshId,
                chatMessages = emptyList(),
                agentTurns = emptyList(),
                agentGoal = "",
                voiceModeActive = false
            )
        }
    }

    fun selectChatSession(sessionId: String) {
        val target = _state.value.chatSessions.firstOrNull { it.id == sessionId } ?: return
        runner.currentSessionId = target.id
        _state.update {
            it.copy(
                currentSessionId = target.id,
                chatMessages = target.messages,
                agentTurns = emptyList()
            )
        }
    }

    fun deleteChatSession(sessionId: String) {
        val updated = chatSessionStore.deleteSession(sessionId)
        _state.update { state ->
            if (state.currentSessionId == sessionId) {
                val fallback = updated.firstOrNull()
                val nextId = fallback?.id ?: "${System.nanoTime()}"
                runner.currentSessionId = nextId
                state.copy(
                    chatSessions = updated,
                    currentSessionId = nextId,
                    chatMessages = fallback?.messages ?: emptyList()
                )
            } else {
                state.copy(chatSessions = updated)
            }
        }
    }

    fun toggleVisionScreenshots(enabled: Boolean) {
        val updated = _state.value.settings.copy(sendScreenshots = enabled)
        store.save(updated)
        _state.update { it.copy(settings = updated) }
    }

    private var lastOnPromptReady: ((String) -> Unit)? = null

    fun toggleMute() {
        val muted = runner.toggleMute()
        if (muted) {
            voice.stopListening()
            _state.update { it.copy(isListening = false, liveTranscript = "") }
        } else if (_state.value.voiceModeActive) {
            lastOnPromptReady?.let { listenContinuously(it) }
        }
    }

    fun startVoiceInput(onPromptReady: (String) -> Unit) {
        lastOnPromptReady = onPromptReady
        if (_state.value.voiceModeActive || _state.value.isListening) {
            voice.stopListening()
            _state.update { it.copy(isListening = false, voiceModeActive = false, liveTranscript = "") }
            return
        }
        if (runner.isMuted.value) runner.setMuted(false)
        _state.update { it.copy(isListening = true, voiceModeActive = true, liveTranscript = "") }
        listenContinuously(onPromptReady)
    }

    private fun listenContinuously(onPromptReady: (String) -> Unit) {
        if (!_state.value.voiceModeActive || runner.isMuted.value) return
        viewModelScope.launch {
            while (_state.value.voiceModeActive && runner.voice.isSpeakingFlow.value) {
                kotlinx.coroutines.delay(150)
            }
            if (!_state.value.voiceModeActive) return@launch
            _state.update { it.copy(isListening = true, liveTranscript = "") }
            voice.startListening(
                onPartial = { partial ->
                    _state.update { it.copy(liveTranscript = partial) }
                },
                onResult = { finalText ->
                    _state.update { it.copy(liveTranscript = "") }
                    if (finalText.isNotBlank() && !runner.voice.isSpeakingFlow.value) {
                        onPromptReady(finalText)
                    }
                    if (_state.value.voiceModeActive && !runner.isMuted.value) {
                        viewModelScope.launch {
                            kotlinx.coroutines.delay(350)
                            listenContinuously(onPromptReady)
                        }
                    } else {
                        _state.update { it.copy(isListening = false) }
                    }
                },
                onError = { _ ->
                    if (_state.value.voiceModeActive && !runner.isMuted.value) {
                        viewModelScope.launch {
                            kotlinx.coroutines.delay(450)
                            listenContinuously(onPromptReady)
                        }
                    } else {
                        _state.update { it.copy(isListening = false) }
                    }
                }
            )
        }
    }

    fun updateSettings(newSettings: AppSettings) {
        store.save(newSettings)
        _state.update {
            it.copy(
                settings = newSettings,
                isConnected = newSettings.directMode && (newSettings.geminiApiKey.isNotBlank() || newSettings.openAiApiKey.isNotBlank()),
                connectionStatus = if (newSettings.directMode) {
                    if (newSettings.aiProvider == "gemini" && newSettings.geminiApiKey.isNotBlank())
                        "Direct Gemini • ${newSettings.geminiModel}"
                    else if (newSettings.aiProvider != "gemini" && newSettings.openAiApiKey.isNotBlank())
                        "Direct ${newSettings.aiProvider.uppercase()} • ${newSettings.openAiModel}"
                    else "Add API Key in Settings"
                } else {
                    "Backend mode"
                },
                statusMessage = "Settings saved"
            )
        }
    }

    fun testConnection() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, statusMessage = null) }
            val res = api.healthCheck(_state.value.settings)
            res.onSuccess { msg ->
                _state.update { it.copy(isLoading = false, isConnected = true, connectionStatus = msg) }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        isConnected = false,
                        connectionStatus = "Offline: ${err.message}"
                    )
                }
            }
        }
    }

    fun refreshTasks() {
        val s = _state.value.settings
        if (s.directMode || s.backendUrl.isBlank()) {
            _state.update {
                it.copy(
                    isLoading = false,
                    isConnected = s.geminiApiKey.isNotBlank() || s.openAiApiKey.isNotBlank()
                )
            }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true) }
            api.listTasks(s)
                .onSuccess { list ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            isConnected = true,
                            tasks = list,
                            connectionStatus = "Connected • ${list.size} task(s)"
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            isConnected = false,
                            statusMessage = "Backend unreachable (${err.message})."
                        )
                    }
                }
        }
    }

    fun generatePlan(prompt: String, repeatRule: String, saveImmediately: Boolean) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, statusMessage = null) }
            api.planTask(_state.value.settings, prompt.trim(), repeatRule, saveImmediately)
                .onSuccess { plan ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            planPreview = plan,
                            statusMessage = "Plan ready via ${plan.providerUsed}"
                        )
                    }
                    if (saveImmediately && plan.createdTask != null) refreshTasks()
                }
                .onFailure { err ->
                    _state.update { it.copy(isLoading = false, statusMessage = "Plan error: ${err.message}") }
                }
        }
    }

    fun runTask(taskId: String) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, statusMessage = "Running task steps...") }
            api.runTask(_state.value.settings, taskId)
                .onSuccess {
                    _state.update { it.copy(isLoading = false, statusMessage = "Task finished") }
                    refreshTasks()
                }
                .onFailure { err ->
                    _state.update { it.copy(isLoading = false, statusMessage = "Run failed: ${err.message}") }
                }
        }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch {
            api.deleteTask(_state.value.settings, taskId)
                .onSuccess { refreshTasks() }
                .onFailure { err ->
                    _state.update { it.copy(statusMessage = "Delete failed: ${err.message}") }
                }
        }
    }

    fun deleteWorkflow(id: String) {
        val updated = workflowStore.deleteById(id)
        _state.update { it.copy(savedWorkflows = updated, statusMessage = "Workflow removed") }
    }

    private fun isHindiGoal(text: String): Boolean {
        if (text.any { it in '\u0900'..'\u097F' }) return true
        return Regex("\\b(kholo|chalu|band|karo|batao|mera|mere|dikhao|likho|bhejo|bhai|hindi)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)
    }

    private fun formatConversationalStep(turn: ReActTurn, hindi: Boolean): String {
        if (turn.done) return turn.summary.ifBlank { turn.observation }
        val tgt = turn.target.ifBlank { turn.text }.ifBlank { turn.direction }
        return when (turn.action.lowercase()) {
            "open_app" -> if (hindi) "$tgt खोल रहा हूँ..." else "Opening $tgt..."
            "tap" -> if (hindi) "$tgt पर टैप कर रहा हूँ..." else "Tapping $tgt..."
            "long_press" -> if (hindi) "$tgt को होल्ड कर रहा हूँ..." else "Holding $tgt..."
            "input_text" -> if (hindi) "'${turn.text}' लिख रहा हूँ..." else "Typing '${turn.text}'..."
            "swipe" -> if (hindi) "स्क्रीन स्क्रॉल कर रहा हूँ..." else "Scrolling screen..."
            "back" -> if (hindi) "पीछे जा रहा हूँ..." else "Going back..."
            "home" -> if (hindi) "होम स्क्रीन पर जा रहा हूँ..." else "Going to Home screen..."
            "open_settings" -> if (hindi) "Settings खोल रहा हूँ..." else "Opening Settings..."
            else -> turn.thought.ifBlank { "Working on step ${turn.step}..." }
        }
    }

    fun startReActAgent(goal: String, maxSteps: Int = 30) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isBlank()) return
        runner.currentSessionId = _state.value.currentSessionId
        runner.startTask(cleanGoal, maxSteps = maxSteps)
    }

    fun stopReActAgent() {
        runner.stopTask(announce = true)
    }

    fun clearMessage() {
        _state.update { it.copy(statusMessage = null) }
    }

    override fun onCleared() {
        voice.release()
        super.onCleared()
    }
}
