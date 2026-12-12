package com.novatask.api.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.novatask.api.data.AppSettings
import com.novatask.api.data.NovaApiClient
import com.novatask.api.data.PlanPreview
import com.novatask.api.data.ReActTurn
import com.novatask.api.data.SettingsStore
import com.novatask.api.data.TaskDto
import com.novatask.api.service.NovaAccessibilityService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NovaUiState(
    val settings: AppSettings = AppSettings(),
    val connectionStatus: String = "Not tested",
    val isConnected: Boolean = false,
    val tasks: List<TaskDto> = emptyList(),
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val planPreview: PlanPreview? = null,
    val isAgentRunning: Boolean = false,
    val agentGoal: String = "",
    val agentTurns: List<ReActTurn> = emptyList()
)

class NovaViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)
    private val api = NovaApiClient()
    private var agentJob: Job? = null

    private val _state = MutableStateFlow(NovaUiState(settings = store.load()))
    val state: StateFlow<NovaUiState> = _state.asStateFlow()

    init {
        val loaded = store.load()
        _state.update {
            it.copy(
                settings = loaded,
                isConnected = loaded.directMode && loaded.geminiApiKey.isNotBlank(),
                connectionStatus = when {
                    loaded.directMode && loaded.geminiApiKey.isNotBlank() -> "Direct Gemini • ${loaded.geminiModel}"
                    loaded.directMode -> "Direct Mode • Add Gemini API Key in API tab"
                    else -> "Backend mode • tap Refresh"
                }
            )
        }
        if (!loaded.directMode && loaded.backendUrl.isNotBlank()) {
            refreshTasks()
        }
    }

    fun updateSettings(newSettings: AppSettings) {
        store.save(newSettings)
        _state.update {
            it.copy(
                settings = newSettings,
                isConnected = newSettings.directMode && newSettings.geminiApiKey.isNotBlank(),
                connectionStatus = if (newSettings.directMode) {
                    if (newSettings.geminiApiKey.isNotBlank()) "Direct Gemini • ${newSettings.geminiModel}"
                    else "Direct Mode • Add Gemini API Key"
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
                    isConnected = s.geminiApiKey.isNotBlank(),
                    connectionStatus = if (s.geminiApiKey.isNotBlank()) {
                        "Direct Gemini Ready • ${s.geminiModel}"
                    } else {
                        "Direct Mode • Paste Gemini API Key in API tab"
                    }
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
                            statusMessage = "Backend unreachable (${err.message}). Switch to Direct Mode."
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
                    if (saveImmediately && plan.createdTask != null) {
                        refreshTasks()
                    }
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

    fun startReActAgent(goal: String, maxSteps: Int = 10) {
        if (goal.isBlank() || _state.value.isAgentRunning) return
        val service = NovaAccessibilityService.instance
        _state.update {
            it.copy(
                isAgentRunning = true,
                agentGoal = goal.trim(),
                agentTurns = emptyList(),
                statusMessage = if (service == null) {
                    "Tip: Enable NovaTask ReAct Accessibility Service for live taps"
                } else {
                    "ReAct agent started..."
                }
            )
        }
        agentJob = viewModelScope.launch {
            val history = mutableListOf<ReActTurn>()
            for (step in 1..maxSteps) {
                val svc = NovaAccessibilityService.instance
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
                    goal = goal.trim(),
                    stepNumber = step,
                    maxSteps = maxSteps,
                    currentPackage = pkg,
                    uiTree = uiTree,
                    nodes = nodes,
                    history = history,
                    screenshotBase64 = shot
                )
                val turn = result.getOrElse { err ->
                    ReActTurn(
                        step = step,
                        thought = "API call error",
                        action = "done",
                        done = true,
                        summary = err.message ?: "Unknown error"
                    )
                }
                val observation = svc?.executeAction(turn)
                    ?: "Dry-run (Accessibility Service off): planned '${turn.action}' on '${turn.target}'"
                val recorded = turn.copy(observation = observation)
                history.add(recorded)
                _state.update { it.copy(agentTurns = history.toList()) }
                if (recorded.done) break
                delay(1200)
            }
            _state.update { it.copy(isAgentRunning = false, statusMessage = "ReAct loop finished") }
        }
    }

    fun stopReActAgent() {
        agentJob?.cancel()
        agentJob = null
        _state.update { it.copy(isAgentRunning = false, statusMessage = "ReAct agent stopped") }
    }

    fun clearMessage() {
        _state.update { it.copy(statusMessage = null) }
    }
}
