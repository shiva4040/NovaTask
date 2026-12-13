package com.novatask.api.service

import android.content.Context
import com.novatask.api.data.ChatSession
import com.novatask.api.data.ChatSessionStore
import com.novatask.api.data.NovaApiClient
import com.novatask.api.data.ReActTurn
import com.novatask.api.data.SavedWorkflow
import com.novatask.api.data.SettingsStore
import com.novatask.api.data.WorkflowStore
import com.novatask.api.ui.NovaChatMessage
import com.novatask.api.voice.NovaVoiceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface NovaBusEvent {
    data class ChatAdded(val sessionId: String, val message: NovaChatMessage, val sessions: List<ChatSession>) : NovaBusEvent
    data class TurnsUpdated(val goal: String, val turns: List<ReActTurn>) : NovaBusEvent
    data class WorkflowsUpdated(val workflows: List<SavedWorkflow>) : NovaBusEvent
    data class StatusNote(val text: String) : NovaBusEvent
}

class NovaAgentRunner private constructor(private val appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val settingsStore = SettingsStore(appContext)
    private val workflowStore = WorkflowStore(appContext)
    private val chatSessionStore = ChatSessionStore(appContext)
    private val api = NovaApiClient()
    val voice = NovaVoiceManager(appContext)

    private var activeJob: Job? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning = _isRunning.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted = _isMuted.asStateFlow()

    private val _events = MutableSharedFlow<NovaBusEvent>(extraBufferCapacity = 64)
    val events = _events.asSharedFlow()

    var currentSessionId: String = chatSessionStore.loadAll().firstOrNull()?.id ?: "${System.nanoTime()}"

    fun isHindi(text: String): Boolean {
        if (text.any { it in '\u0900'..'\u097F' }) return true
        return Regex("\\b(kholo|chalu|band|karo|batao|mera|mere|dikhao|likho|bhejo|bhai|hindi|kya|kaise|aur)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)
    }

    fun toggleMute(): Boolean {
        val next = !_isMuted.value
        voice.isMuted = next
        if (next) voice.stopSpeaking()
        _isMuted.value = next
        return next
    }

    fun speakDirect(text: String, queue: Boolean = false) {
        if (text.isNotBlank()) voice.speak(text, queue = queue)
    }

    private fun emitChat(isUser: Boolean, text: String, stepTag: String? = null) {
        if (text.isBlank()) return
        val existing = chatSessionStore.loadAll().firstOrNull { it.id == currentSessionId }
        val newMsg = NovaChatMessage(
            id = "${System.nanoTime()}",
            isUser = isUser,
            text = text,
            stepTag = stepTag
        )
        val updatedMessages = (existing?.messages ?: emptyList()) + newMsg
        val title = updatedMessages.firstOrNull { it.isUser }?.text
            ?.trim()?.take(42)?.ifBlank { "New Chat" } ?: "New Chat"
        val updatedSessions = chatSessionStore.upsertSession(
            ChatSession(
                id = currentSessionId,
                title = title,
                updatedAt = System.currentTimeMillis(),
                messages = updatedMessages
            )
        )
        _events.tryEmit(NovaBusEvent.ChatAdded(currentSessionId, newMsg, updatedSessions))
    }

    private fun formatStepText(turn: ReActTurn, hindi: Boolean): String {
        if (turn.done) {
            val cleanSummary = turn.summary.trim()
            if (cleanSummary.isNotBlank()) return cleanSummary
            val obs = turn.observation.trim()
            if (obs.isNotBlank()) return if (hindi) "काम पूरा हो गया: $obs" else "Completed: $obs"
            return if (hindi) "काम पूरा हो गया है।" else "Task completed."
        }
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
            else -> turn.thought.ifBlank { if (hindi) "अगला कदम कर रहा हूँ..." else "Working on next step..." }
        }
    }

    fun startTask(goal: String, maxSteps: Int = 80) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isBlank()) return

        // Replace any stuck/previous task immediately so Orb "Go" always works
        activeJob?.cancel()
        voice.stopSpeaking()

        val hindi = isHindi(cleanGoal)
        val svc = NovaAccessibilityService.instance
        svc?.showOrb()

        emitChat(isUser = true, text = cleanGoal)
        _isRunning.value = true

        activeJob = scope.launch {
            val history = mutableListOf<ReActTurn>()
            var hadError = false
            var lastActionKey: String? = null
            var lastAnnouncedText: String? = null
            var consecutiveSameCount = 0

            val initialSettings = settingsStore.load()
            val planText = if (cleanGoal.length > 35 || cleanGoal.contains(" and ", ignoreCase = true) || cleanGoal.contains(".")) {
                api.generateSubGoalPlan(initialSettings, cleanGoal)
            } else {
                ""
            }

            for (step in 1..maxSteps) {
                val activeSvc = NovaAccessibilityService.instance
                val snapshot = activeSvc?.captureUiSnapshot()
                val uiTree = snapshot?.treeText ?: "(No Accessibility snapshot)"
                val nodes = snapshot?.nodes ?: emptyList()
                val pkg = snapshot?.packageName.orEmpty()
                val settings = settingsStore.load()
                val shot = if (settings.sendScreenshots && activeSvc != null) {
                    activeSvc.captureScreenshotBase64()
                } else {
                    null
                }

                val result = api.nextReActStep(
                    settings = settings,
                    goal = cleanGoal,
                    stepNumber = step,
                    maxSteps = maxSteps,
                    currentPackage = pkg,
                    uiTree = uiTree,
                    nodes = nodes,
                    history = history,
                    screenshotBase64 = shot,
                    planText = planText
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

                // Guard against premature done=true right after open_app/search/scroll on multi-step creation tasks
                val prevAction = history.lastOrNull()?.action?.lowercase()
                val looksIncomplete = turn.done && !hadError && history.isNotEmpty() && step < 8 &&
                    prevAction in setOf("open_app", "home", "swipe", "input_text", "wait") &&
                    Regex("\\b(create|make|save|collection|send|post|banao|banana|calculate|multiply|add|set)\\b", RegexOption.IGNORE_CASE)
                        .containsMatchIn(cleanGoal)
                val effectiveTurn = if (looksIncomplete) {
                    turn.copy(
                        done = false,
                        action = "wait",
                        observation = "Premature done rejected: you only ran '$prevAction' and have NOT finished '$cleanGoal'. Inspect the current screen and execute the remaining steps."
                    )
                } else {
                    turn
                }

                val actionKey = "${effectiveTurn.action.lowercase()}|${effectiveTurn.target.trim()}|${effectiveTurn.text.trim()}|${effectiveTurn.direction.trim()}"
                val isRepeatedAction = !effectiveTurn.done && actionKey == lastActionKey

                val rawObservation = if (looksIncomplete) {
                    effectiveTurn.observation
                } else {
                    activeSvc?.executeAction(effectiveTurn)
                        ?: "Dry-run: ${effectiveTurn.action} '${effectiveTurn.target.ifBlank { effectiveTurn.text }}'"
                }

                val finalObservation = if (isRepeatedAction) {
                    consecutiveSameCount++
                    "$rawObservation [WARNING: Repeated identical action '$actionKey' — choose a DIFFERENT UI element, scroll, or set done=true]"
                } else {
                    consecutiveSameCount = 0
                    rawObservation
                }

                val recorded = effectiveTurn.copy(observation = finalObservation)
                history.add(recorded)
                _events.tryEmit(NovaBusEvent.TurnsUpdated(cleanGoal, history.toList()))

                val stepText = formatStepText(recorded, hindi)
                val shouldAnnounce = recorded.done || (!looksIncomplete && !isRepeatedAction && stepText != lastAnnouncedText)

                if (shouldAnnounce) {
                    lastAnnouncedText = stepText
                    activeSvc?.updateOrbStep(if (recorded.done) "Done" else stepText.take(36))
                    emitChat(isUser = false, text = stepText, stepTag = if (recorded.done) "DONE" else "STEP $step")
                    voice.speak(stepText, queue = true)
                }

                lastActionKey = actionKey
                if (recorded.done || consecutiveSameCount >= 3) break
                delay(950)
            }

            if (!hadError && history.isNotEmpty() && NovaAccessibilityService.instance != null && history.lastOrNull()?.done == true) {
                val rawSummary = history.lastOrNull()?.summary?.ifBlank { "Completed in ${history.size} steps" }
                    ?: "Completed"
                val activeSettings = settingsStore.load()
                val verified = api.verifyAndRefineWorkflowWithAi(
                    settings = activeSettings,
                    goal = cleanGoal,
                    steps = history.toList(),
                    summary = rawSummary
                ).getOrNull()
                if (verified != null && verified.valid && verified.refinedSteps.isNotEmpty()) {
                    val updated = workflowStore.saveSuccessfulWorkflow(
                        cleanGoal,
                        verified.refinedSteps,
                        verified.summary
                    )
                    _events.tryEmit(NovaBusEvent.WorkflowsUpdated(updated))
                }
            }

            delay(1200)
            NovaAccessibilityService.instance?.updateOrbStep(null)
            _isRunning.value = false
        }
    }

    fun stopTask(announce: Boolean = true) {
        activeJob?.cancel()
        activeJob = null
        voice.stopSpeaking()
        NovaAccessibilityService.instance?.updateOrbStep(null)
        _isRunning.value = false
        if (announce) {
            emitChat(isUser = false, text = "Task stopped.", stepTag = "STOP")
            _events.tryEmit(NovaBusEvent.StatusNote("Stopped"))
        }
    }

    companion object {
        @Volatile
        private var INSTANCE: NovaAgentRunner? = null

        fun get(context: Context): NovaAgentRunner {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: NovaAgentRunner(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
