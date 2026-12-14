package com.novatask.api.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.novatask.api.ai.ModelRole
import com.novatask.api.ai.ModelRouter
import com.novatask.api.ai.RouterCallLog
import com.novatask.api.ai.TaskDifficulty
import com.novatask.api.ai.VerifierOutcome
import com.novatask.api.ai.buildRouterFromSettings
import com.novatask.api.data.ChatSession
import com.novatask.api.data.ChatSessionStore
import com.novatask.api.data.NovaApiClient
import com.novatask.api.data.ReActTurn
import com.novatask.api.data.SavedWorkflow
import com.novatask.api.data.SettingsStore
import com.novatask.api.data.WorkflowStore
import com.novatask.api.planner.AtomicPlanStep
import com.novatask.api.planner.NovaPlanner
import com.novatask.api.planner.RepeatDetector
import com.novatask.api.planner.RiskyActionGuard
import com.novatask.api.planner.ScreenFingerprint
import com.novatask.api.planner.StepStatus
import com.novatask.api.planner.SuccessVerifier
import com.novatask.api.planner.TaskExecutionState
import com.novatask.api.planner.TrackedStep
import com.novatask.api.ui.NovaChatMessage
import com.novatask.api.voice.NovaVoiceManager
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withContext
import org.json.JSONObject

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
    private var activeRouter: ModelRouter? = null
    private var riskyDecisionDeferred: CompletableDeferred<Boolean>? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning = _isRunning.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted = _isMuted.asStateFlow()

    private val _routerLogs = MutableStateFlow<List<RouterCallLog>>(emptyList())
    val routerLogs = _routerLogs.asStateFlow()

    private val _pendingRiskyStep = MutableStateFlow<AtomicPlanStep?>(null)
    val pendingRiskyStep = _pendingRiskyStep.asStateFlow()

    private val _events = MutableSharedFlow<NovaBusEvent>(extraBufferCapacity = 64)
    val events = _events.asSharedFlow()

    var currentSessionId: String = chatSessionStore.loadAll().firstOrNull()?.id ?: "${System.nanoTime()}"

    fun isNetworkAvailable(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun isHindi(text: String): Boolean {
        if (text.any { it in '\u0900'..'\u097F' }) return true
        return Regex("\\b(kholo|chalu|band|karo|batao|mera|mere|dikhao|likho|bhejo|bhai|hindi|kya|kaise|aur)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)
    }

    fun toggleMute(): Boolean {
        val next = !_isMuted.value
        setMuted(next)
        return next
    }

    fun setMuted(muted: Boolean) {
        voice.isMuted = muted
        if (muted) voice.stopSpeaking()
        _isMuted.value = muted
    }

    fun speakDirect(text: String, queue: Boolean = false) {
        if (text.isNotBlank()) voice.speak(text, queue = queue)
    }

    fun resolveRiskyConfirmation(approved: Boolean) {
        _pendingRiskyStep.value = null
        riskyDecisionDeferred?.complete(approved)
        riskyDecisionDeferred = null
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

    private fun speakIfAllowed(talkativeness: String, isMajor: Boolean, text: String, queue: Boolean = true) {
        if (talkativeness == "silent") return
        if (talkativeness == "major_only" && !isMajor) return
        voice.speak(text, queue = queue)
    }

    fun startTask(goal: String, maxSteps: Int = 45, maxDurationMs: Long = 180_000L) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isBlank()) return

        stopTask(announce = false)

        val hindi = isHindi(cleanGoal)
        val settings = settingsStore.load()
        val router = buildRouterFromSettings(settings) { isNetworkAvailable() }
        activeRouter = router
        val planner = NovaPlanner(router)

        val svc = NovaAccessibilityService.instance
        svc?.showOrb()

        emitChat(isUser = true, text = cleanGoal)
        _isRunning.value = true

        activeJob = scope.launch {
            val state = TaskExecutionState(goal = cleanGoal)
            val history = mutableListOf<ReActTurn>()
            val recentActionKeys = mutableListOf<String>()
            val announcedStepNumbers = mutableSetOf<Int>()
            var hadError = false

            val difficulty = router.classifyDifficulty(cleanGoal)
            if (difficulty != TaskDifficulty.SIMPLE) {
                val initSnap = svc?.captureUiSnapshot()
                val compactInit = initSnap?.let { ScreenFingerprint.compactUiTree(it.nodes) }.orEmpty()
                val planResult = withContext(Dispatchers.IO) {
                    planner.createValidatedPlan(cleanGoal, compactInit)
                }
                planResult.getOrNull()?.forEach { step ->
                    state.steps.add(TrackedStep(step = step))
                }
            }

            if (state.steps.isEmpty()) {
                state.steps.add(
                    TrackedStep(
                        step = AtomicPlanStep(
                            stepNumber = 1,
                            description = if (hindi) "लक्ष्य पूरा कर रहा हूँ: $cleanGoal" else "Executing: $cleanGoal",
                            actionType = "wait",
                            successCheck = "Goal completed"
                        )
                    )
                )
            }

            while (state.currentStepIndex < state.steps.size &&
                state.totalStepsExecuted < maxSteps &&
                (System.currentTimeMillis() - state.startedAtMs) < maxDurationMs
            ) {
                val tracked = state.currentStep() ?: break
                tracked.status = StepStatus.RUNNING
                state.totalStepsExecuted++

                val activeSvc = NovaAccessibilityService.instance
                val snapshot = activeSvc?.captureUiSnapshot()
                val nodes = snapshot?.nodes ?: emptyList()
                val pkg = snapshot?.packageName.orEmpty()
                val compactTree = ScreenFingerprint.compactUiTree(nodes)
                val prevFp = ScreenFingerprint.compute(pkg, nodes)
                state.screenFingerprints.add(prevFp)

                if (RepeatDetector.isScreenStuck(state.screenFingerprints, threshold = 3)) {
                    activeSvc?.executeAction(ReActTurn(step = state.totalStepsExecuted, thought = "Recovering", action = "back"))
                    delay(700)
                }

                // Speak step description ONCE only; retries use distinct wording
                val stepDesc = tracked.step.description
                if (announcedStepNumbers.add(tracked.step.stepNumber)) {
                    activeSvc?.updateOrbStep(stepDesc.take(36))
                    emitChat(isUser = false, text = stepDesc, stepTag = "STEP ${tracked.step.stepNumber}")
                    speakIfAllowed(settings.talkativeness, isMajor = tracked.retries == 0, text = stepDesc)
                } else if (tracked.retries > 0) {
                    val retryMsg = if (hindi) "वह तरीका काम नहीं आया, दूसरा तरीका आज़मा रहा हूँ।" else "That did not work, trying another way."
                    emitChat(isUser = false, text = retryMsg, stepTag = "RETRY ${tracked.retries}")
                    speakIfAllowed(settings.talkativeness, isMajor = false, text = retryMsg)
                }

                val role = when {
                    nodes.isEmpty() || settings.sendScreenshots -> ModelRole.VISION
                    difficulty == TaskDifficulty.COMPLEX -> ModelRole.FAST_ACTION
                    else -> ModelRole.FAST_ACTION
                }
                val shot = if (role == ModelRole.VISION && activeSvc != null) {
                    activeSvc.captureScreenshotBase64()
                } else {
                    null
                }

                val loopPrompt = """Current Step #${tracked.step.stepNumber}: ${tracked.step.description}
Expected action: ${tracked.step.actionType} target="${tracked.step.target}" text="${tracked.step.text}"
Success check: ${tracked.step.successCheck}
Done so far: ${state.doneSummaryText()}
${if (tracked.lastError.isNotBlank()) "Previous attempt failed: ${tracked.lastError}. Change strategy." else ""}
Return ONLY JSON:
{"thought":"...","action":"tap|long_press|input_text|swipe|open_app|open_url|open_settings|back|home|wait|done","node_index":-1,"target":"...","x":0,"y":0,"text":"...","direction":"up|down|left|right","done":false,"summary":"..."}
Package: $pkg
CompactUI:
$compactTree"""

                val cacheKey = "${role.name}|$prevFp|${tracked.step.stepNumber}|${tracked.retries}"
                val aiRes = withContext(Dispatchers.IO) {
                    router.routeWithFallback(
                        role = role,
                        prompt = loopPrompt,
                        screenshotBase64 = shot,
                        maxTokens = 512,
                        cacheKey = cacheKey,
                        validator = { txt -> txt.contains("{") && txt.contains("action") }
                    )
                }
                _routerLogs.value = router.logs.toList()

                val completion = aiRes.getOrNull()
                if (completion == null) {
                    hadError = true
                    emitChat(isUser = false, text = aiRes.exceptionOrNull()?.message ?: "API error", stepTag = "ERROR")
                    break
                }

                val turn = parseTurnJson(state.totalStepsExecuted, completion.text, completion.providerId)
                val actionKey = "${turn.action}|${turn.target}|${turn.text}"

                if (RepeatDetector.isRepeatedAction(recentActionKeys, actionKey)) {
                    tracked.lastError = "Repeated identical action '$actionKey'"
                    tracked.retries++
                    if (tracked.retries >= 3) {
                        tracked.status = StepStatus.FAILED
                        state.currentStepIndex++
                    }
                    continue
                }
                recentActionKeys.add(actionKey)

                // Safety gate + optional multi-model verifier for risky steps
                val risky = tracked.step.isRisky || RiskyActionGuard.isRisky(turn.action, turn.thought, turn.target, turn.text)
                if (risky) {
                    val verifyPrompt = """Check if action ${turn.action} on target="${turn.target}" text="${turn.text}" safely matches step "${tracked.step.description}" on screen:
$compactTree
Return ONLY JSON: {"approved":true,"reason":"..."}"""
                    val outcome = withContext(Dispatchers.IO) {
                        router.verifyImportantAction(completion.providerId, verifyPrompt) { resp ->
                            runCatching {
                                val obj = JSONObject(resp.substring(resp.indexOf('{'), resp.lastIndexOf('}') + 1))
                                obj.optBoolean("approved", true) to obj.optString("reason", "")
                            }.getOrDefault(true to "")
                        }
                    }
                    _routerLogs.value = router.logs.toList()

                    val warnMsg = when (outcome) {
                        is VerifierOutcome.Approved -> if (hindi)
                            "सुरक्षा पुष्टि: '${tracked.step.description}' चलाने के लिए अनुमति दें।"
                        else
                            "Safety check: tap Allow to confirm '${tracked.step.description}'."
                        is VerifierOutcome.Rejected -> if (hindi)
                            "सत्यापन असहमति (${outcome.reason}) — आगे बढ़ने के लिए पुष्टि करें।"
                        else
                            "Verifier flagged (${outcome.reason}) — confirm to proceed."
                    }
                    _pendingRiskyStep.value = tracked.step
                    emitChat(isUser = false, text = warnMsg, stepTag = "CONFIRM")
                    speakIfAllowed(settings.talkativeness, isMajor = true, text = warnMsg)

                    val deferred = CompletableDeferred<Boolean>()
                    riskyDecisionDeferred = deferred
                    val allowed = deferred.await()
                    if (!allowed) {
                        tracked.status = StepStatus.SKIPPED
                        state.currentStepIndex++
                        continue
                    }
                }

                val obs = activeSvc?.executeAction(turn)
                    ?: "Dry-run: ${turn.action} '${turn.target.ifBlank { turn.text }}'"
                delay(850)

                val afterSnap = activeSvc?.captureUiSnapshot()
                val newFp = afterSnap?.let { ScreenFingerprint.compute(it.packageName, it.nodes) } ?: prevFp
                val visibleText = afterSnap?.treeText.orEmpty()
                val passed = SuccessVerifier.didStepSucceed(tracked.step, prevFp, newFp, visibleText, obs)

                val recorded = turn.copy(observation = obs)
                history.add(recorded)
                _events.tryEmit(NovaBusEvent.TurnsUpdated(cleanGoal, history.toList()))

                if (passed || turn.done) {
                    tracked.status = StepStatus.DONE
                    state.completedSummaries.add(tracked.step.description)
                    state.currentStepIndex++
                    if (turn.done && state.currentStepIndex >= state.steps.size) break
                } else {
                    tracked.retries++
                    tracked.lastError = obs
                    if (tracked.retries >= 3) {
                        // Recovery ladder: scroll/back -> skip
                        activeSvc?.executeAction(ReActTurn(step = state.totalStepsExecuted, thought = "Recovery swipe", action = "swipe", direction = "up"))
                        tracked.status = StepStatus.FAILED
                        state.currentStepIndex++
                    }
                }
            }

            val doneSummary = if (!hadError && state.completedSummaries.isNotEmpty()) {
                if (hindi) "काम पूरा हुआ: ${state.completedSummaries.last()}" else "Completed: ${state.completedSummaries.joinToString(" -> ")}"
            } else if (state.totalStepsExecuted >= maxSteps || (System.currentTimeMillis() - state.startedAtMs) >= maxDurationMs) {
                if (hindi) "सीमा पूरी होने के कारण रुका (${state.currentStep()?.step?.description ?: ""})" else "Stopped at limit on: ${state.currentStep()?.step?.description ?: "task"}"
            } else {
                history.lastOrNull()?.summary?.ifBlank { "Finished" } ?: "Finished"
            }

            emitChat(isUser = false, text = doneSummary, stepTag = "DONE")
            speakIfAllowed(settings.talkativeness, isMajor = true, text = doneSummary)

            if (!hadError && history.isNotEmpty() && NovaAccessibilityService.instance != null) {
                val activeSettings = settingsStore.load()
                val verified = withContext(Dispatchers.IO) {
                    api.verifyAndRefineWorkflowWithAi(activeSettings, cleanGoal, history.toList(), doneSummary).getOrNull()
                }
                if (verified != null && verified.valid && verified.refinedSteps.isNotEmpty()) {
                    val updated = workflowStore.saveSuccessfulWorkflow(cleanGoal, verified.refinedSteps, verified.summary)
                    _events.tryEmit(NovaBusEvent.WorkflowsUpdated(updated))
                }
            }

            NovaAccessibilityService.instance?.updateOrbStep(null)
            _isRunning.value = false
        }
    }

    private fun parseTurnJson(step: Int, raw: String, provider: String): ReActTurn {
        return try {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            val obj = JSONObject(if (start >= 0 && end > start) raw.substring(start, end + 1) else raw)
            ReActTurn(
                step = step,
                thought = obj.optString("thought", ""),
                action = obj.optString("action", "wait"),
                nodeIndex = obj.optInt("node_index", -1),
                target = obj.optString("target", ""),
                x = obj.optInt("x", 0),
                y = obj.optInt("y", 0),
                text = obj.optString("text", ""),
                direction = obj.optString("direction", "up"),
                done = obj.optBoolean("done", false),
                summary = obj.optString("summary", ""),
                providerUsed = provider
            )
        } catch (_: Exception) {
            ReActTurn(step = step, thought = "Parse fallback", action = "wait", providerUsed = provider)
        }
    }

    fun stopTask(announce: Boolean = true) {
        activeRouter?.cancelAllPending()
        activeJob?.cancel()
        activeJob = null
        resolveRiskyConfirmation(false)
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
