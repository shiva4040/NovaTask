package com.novatask.api.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.novatask.api.data.AppSettings
import com.novatask.api.data.NovaApiClient
import com.novatask.api.data.PlanPreview
import com.novatask.api.data.ReActTurn
import com.novatask.api.data.SavedWorkflow
import com.novatask.api.data.SettingsStore
import com.novatask.api.data.TaskDto
import com.novatask.api.data.WorkflowStore
import com.novatask.api.service.NovaAccessibilityService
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
    val chatMessages: List<NovaChatMessage> = emptyList(),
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
    private val api = NovaApiClient()
    private val voice = NovaVoiceManager(app)
    private var agentJob: Job? = null

    private val _state = MutableStateFlow(
        NovaUiState(
            settings = store.load(),
            savedWorkflows = workflowStore.loadAll()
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
    }

    private fun appendChat(isUser: Boolean, text: String, stepTag: String? = null) {
        if (text.isBlank()) return
        _state.update {
            it.copy(
                chatMessages = it.chatMessages + NovaChatMessage(
                    id = "${System.nanoTime()}",
                    isUser = isUser,
                    text = text,
                    stepTag = stepTag
                )
            )
        }
    }

    fun toggleMute() {
        val next = !_state.value.isMuted
        voice.isMuted = next
        if (next) voice.stopSpeaking()
        _state.update { it.copy(isMuted = next) }
    }

    fun startVoiceInput(onPromptReady: (String) -> Unit) {
        if (_state.value.isListening) {
            voice.stopListening()
            _state.update { it.copy(isListening = false) }
            return
        }
        _state.update { it.copy(isListening = true, liveTranscript = "") }
        voice.startListening(
            onPartial = { partial ->
                _state.update { it.copy(liveTranscript = partial) }
            },
            onResult = { finalText ->
                _state.update { it.copy(isListening = false, liveTranscript = "") }
                if (finalText.isNotBlank()) onPromptReady(finalText)
            },
            onError = { err ->
                _state.update { it.copy(isListening = false, statusMessage = err) }
            }
        )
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

    fun startReActAgent(goal: String, maxSteps: Int = 25) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isBlank() || _state.value.isAgentRunning) return
        val service = NovaAccessibilityService.instance
        service?.showOrb()

        appendChat(isUser = true, text = cleanGoal)
        val startMsg = if (service == null) {
            "Accessibility service is off — running dry-run preview. Enable NovaTask in Accessibility for live screen taps."
        } else {
            "Starting: $cleanGoal"
        }
        appendChat(isUser = false, text = startMsg, stepTag = "START")
        voice.speak(startMsg, queue = false)

        _state.update {
            it.copy(
                isAgentRunning = true,
                agentGoal = cleanGoal,
                agentTurns = emptyList(),
                statusMessage = null
            )
        }

        agentJob = viewModelScope.launch {
            val history = mutableListOf<ReActTurn>()
            var hadError = false
            for (step in 1..maxSteps) {
                val svc = NovaAccessibilityService.instance
                svc?.updateOrbStep("Step $step: Observing...")
                val snapshot = svc?.captureUiSnapshot()
                val nodes = snapshot?.nodes ?: emptyList()
                val uiTree = snapshot?.treeText.orEmpty()
                val pkg = snapshot?.packageName.orEmpty()
                val shot = if (_state.value.settings.sendScreenshots && svc != null) {
                    svc.captureScreenshotBase64()
                } else {
                    null
                }
                val result = api.nextReActStep(
                    settings = _state.value.settings,
                    goal = cleanGoal,
                    stepNumber = step,
                    maxSteps = maxSteps,
                    currentPackage = pkg,
                    uiTree = uiTree,
                    nodes = nodes,
                    history = history,
                    screenshotBase64 = shot
                )
                val turn = result.getOrElse { err ->
                    hadError = true
                    ReActTurn(
                        step = step,
                        thought = "API call error",
                        action = "done",
                        done = true,
                        summary = err.message ?: "Unknown error"
                    )
                }
                val observation = svc?.executeAction(turn)
                    ?: "Dry-run: ${turn.action} '${turn.target.ifBlank { turn.text }}'"
                val recorded = turn.copy(observation = observation)
                history.add(recorded)

                val stepText = if (recorded.done) {
                    recorded.summary.ifBlank { observation }
                } else {
                    val tgt = recorded.target.ifBlank { recorded.text }
                    "Step $step (${recorded.action.uppercase()}): ${tgt.ifBlank { recorded.thought }}"
                }
                svc?.updateOrbStep(if (recorded.done) "Done" else stepText.take(36))
                appendChat(isUser = false, text = stepText, stepTag = if (recorded.done) "DONE" else "STEP $step")
                voice.speak(stepText, queue = true)

                _state.update { it.copy(agentTurns = history.toList()) }
                if (recorded.done) break
                delay(1100)
            }

            if (!hadError && history.isNotEmpty() && NovaAccessibilityService.instance != null) {
                val finalSummary = history.lastOrNull()?.summary?.ifBlank { "Completed in ${history.size} steps" }
                    ?: "Completed"
                val updated = workflowStore.saveSuccessfulWorkflow(cleanGoal, history.toList(), finalSummary)
                _state.update { it.copy(savedWorkflows = updated) }
            }

            NovaAccessibilityService.instance?.updateOrbStep(null)
            _state.update { it.copy(isAgentRunning = false) }
        }
    }

    fun stopReActAgent() {
        agentJob?.cancel()
        agentJob = null
        voice.stopSpeaking()
        NovaAccessibilityService.instance?.updateOrbStep(null)
        appendChat(isUser = false, text = "Stopped.", stepTag = "STOP")
        _state.update { it.copy(isAgentRunning = false, statusMessage = "Stopped") }
    }

    fun clearMessage() {
        _state.update { it.copy(statusMessage = null) }
    }

    override fun onCleared() {
        voice.release()
        super.onCleared()
    }
}
