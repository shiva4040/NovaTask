package com.novatask.api.ai

import kotlinx.coroutines.CancellationException

enum class ModelRole {
    PLANNER,
    FAST_ACTION,
    VISION,
    VERIFIER,
    OFFLINE
}

enum class TaskDifficulty {
    SIMPLE,
    MEDIUM,
    COMPLEX
}

data class AiCompletionResult(
    val text: String,
    val providerId: String,
    val model: String,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val latencyMs: Long = 0,
    val estimatedCostUsd: Double = 0.0
)

data class RouterCallLog(
    val timestampMs: Long,
    val role: ModelRole,
    val providerId: String,
    val model: String,
    val latencyMs: Long,
    val tokens: Int,
    val costUsd: Double,
    val success: Boolean,
    val note: String = ""
)

interface AiProviderClient {
    val id: String
    val modelName: String
    val supportsVision: Boolean
    val isOfflineCapable: Boolean
    fun isConfigured(): Boolean
    suspend fun complete(
        prompt: String,
        screenshotBase64: String? = null,
        maxTokens: Int = 1024
    ): AiCompletionResult
    fun cancelPending() {}
}

class TaskCostTracker(
    val maxCalls: Int = 60,
    val maxTokens: Int = 120_000,
    val maxCostUsd: Double = 0.50
) {
    var callsUsed: Int = 0
        private set
    var tokensUsed: Int = 0
        private set
    var costUsd: Double = 0.0
        private set

    fun canMakeCall(): Boolean {
        return callsUsed < maxCalls && tokensUsed < maxTokens && costUsd < maxCostUsd
    }

    fun budgetExceededReason(): String? = when {
        callsUsed >= maxCalls -> "API call limit reached ($callsUsed/$maxCalls)"
        tokensUsed >= maxTokens -> "Token budget reached ($tokensUsed/$maxTokens)"
        costUsd >= maxCostUsd -> "Cost limit reached ($${"%.3f".format(costUsd)}/$${"%.2f".format(maxCostUsd)})"
        else -> null
    }

    fun record(result: AiCompletionResult) {
        callsUsed++
        tokensUsed += (result.promptTokens + result.completionTokens)
        costUsd += result.estimatedCostUsd
    }
}

sealed interface VerifierOutcome {
    data class Approved(val providerUsed: String) : VerifierOutcome
    data class Rejected(val reason: String, val needsUserConfirmation: Boolean) : VerifierOutcome
}

class ModelRouter(
    private val providers: List<AiProviderClient>,
    private val providerOrder: List<String>,
    val costTracker: TaskCostTracker = TaskCostTracker(),
    private val isNetworkAvailable: () -> Boolean = { true },
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    val logs = mutableListOf<RouterCallLog>()
    private val cache = mutableMapOf<String, AiCompletionResult>()

    fun classifyDifficulty(goal: String): TaskDifficulty {
        val g = goal.trim().lowercase()
        val wordCount = g.split(Regex("\\s+")).size
        val hasMultiClause = g.contains(" and ") || g.contains(" then ") || g.contains("aur ") ||
            g.contains(",") || g.contains(".") || Regex("\\b\\d+\\b").containsMatchIn(g)
        val hasComplexVerbs = Regex("\\b(create|collection|compare|find|filter|all|every|banao|save|send|pay|transfer)\\b")
            .containsMatchIn(g)
        return when {
            wordCount <= 5 && !hasMultiClause && !hasComplexVerbs -> TaskDifficulty.SIMPLE
            hasMultiClause || hasComplexVerbs || wordCount >= 12 -> TaskDifficulty.COMPLEX
            else -> TaskDifficulty.MEDIUM
        }
    }

    fun orderedProvidersForRole(role: ModelRole, excludedIds: Set<String> = emptySet()): List<AiProviderClient> {
        val configured = providers.filter { it.isConfigured() && it.id !in excludedIds }
        if (!isNetworkAvailable() || role == ModelRole.OFFLINE) {
            return configured.filter { it.isOfflineCapable }
        }
        val remote = configured.filter { !it.isOfflineCapable }
        val roleWeight: (AiProviderClient) -> Int = when (role) {
            ModelRole.PLANNER, ModelRole.VERIFIER -> { p ->
                when (p.id) {
                    "anthropic" -> 0
                    "openai" -> 1
                    "gemini" -> 2
                    "groq" -> 3
                    else -> 4
                }
            }
            ModelRole.FAST_ACTION -> { p ->
                when (p.id) {
                    "groq" -> 0
                    "gemini" -> 1
                    "openai" -> 2
                    "anthropic" -> 3
                    else -> 4
                }
            }
            ModelRole.VISION -> { p ->
                if (!p.supportsVision) 99 else when (p.id) {
                    "gemini" -> 0
                    "openai" -> 1
                    "anthropic" -> 2
                    else -> 3
                }
            }
            ModelRole.OFFLINE -> { _ -> 0 }
        }

        val orderMap = providerOrder.withIndex().associate { it.value.lowercase() to it.index }
        val baseList = if (role == ModelRole.VISION) {
            remote.filter { it.supportsVision }.ifEmpty { remote }
        } else {
            remote
        }
        return baseList.sortedWith(
            compareBy<AiProviderClient>(
                { roleWeight(it) },
                { orderMap[it.id.lowercase()] ?: 50 }
            )
        )
    }

    suspend fun routeWithFallback(
        role: ModelRole,
        prompt: String,
        screenshotBase64: String? = null,
        maxTokens: Int = 1024,
        cacheKey: String? = null,
        excludedProviders: Set<String> = emptySet(),
        validator: ((String) -> Boolean)? = null
    ): Result<AiCompletionResult> {
        if (cacheKey != null) {
            cache[cacheKey]?.let { cached ->
                return Result.success(cached)
            }
        }

        val budgetErr = costTracker.budgetExceededReason()
        if (budgetErr != null) {
            return Result.failure(IllegalStateException(budgetErr))
        }

        val candidates = orderedProvidersForRole(role, excludedProviders)
        if (candidates.isEmpty()) {
            val offlineFallback = providers.firstOrNull { it.isOfflineCapable && it.isConfigured() }
            if (!isNetworkAvailable() && offlineFallback != null) {
                val res = offlineFallback.complete(prompt, null, maxTokens)
                logs.add(RouterCallLog(clockMs(), ModelRole.OFFLINE, res.providerId, res.model, res.latencyMs, 0, 0.0, true, "Offline fallback"))
                return Result.success(res)
            }
            return Result.failure(IllegalStateException("No configured AI provider available for role $role"))
        }

        var lastErr: Throwable? = null
        for (provider in candidates) {
            for (attempt in 0..1) {
                if (!costTracker.canMakeCall()) {
                    return Result.failure(IllegalStateException(costTracker.budgetExceededReason() ?: "Budget exceeded"))
                }
                val start = clockMs()
                try {
                    val shot = if (provider.supportsVision) screenshotBase64 else null
                    val res = provider.complete(prompt, shot, maxTokens)
                    costTracker.record(res)
                    val valid = validator?.invoke(res.text) ?: true
                    if (!valid) {
                        logs.add(
                            RouterCallLog(
                                clockMs(), role, provider.id, res.model,
                                (clockMs() - start).coerceAtLeast(res.latencyMs),
                                res.promptTokens + res.completionTokens,
                                res.estimatedCostUsd, false, "Malformed output (attempt ${attempt + 1})"
                            )
                        )
                        lastErr = IllegalArgumentException("Malformed output from ${provider.id}")
                        continue
                    }
                    logs.add(
                        RouterCallLog(
                            clockMs(), role, provider.id, res.model,
                            (clockMs() - start).coerceAtLeast(res.latencyMs),
                            res.promptTokens + res.completionTokens,
                            res.estimatedCostUsd, true, if (attempt > 0) "Recovered on retry" else ""
                        )
                    )
                    if (cacheKey != null) cache[cacheKey] = res
                    return Result.success(res)
                } catch (c: CancellationException) {
                    throw c
                } catch (e: Exception) {
                    lastErr = e
                    logs.add(
                        RouterCallLog(
                            clockMs(), role, provider.id, provider.modelName,
                            clockMs() - start, 0, 0.0, false,
                            e.message?.take(80) ?: "Provider error"
                        )
                    )
                }
            }
        }
        return Result.failure(lastErr ?: IllegalStateException("All providers failed for role $role"))
    }

    suspend fun verifyImportantAction(
        primaryProviderId: String,
        verificationPrompt: String,
        parseApproved: (String) -> Pair<Boolean, String>
    ): VerifierOutcome {
        val second = routeWithFallback(
            role = ModelRole.VERIFIER,
            prompt = verificationPrompt,
            maxTokens = 256,
            excludedProviders = setOf(primaryProviderId)
        )
        val secondRes = second.getOrNull()
            ?: return VerifierOutcome.Approved(primaryProviderId)

        val (ok2, reason2) = parseApproved(secondRes.text)
        if (ok2) return VerifierOutcome.Approved(secondRes.providerId)

        // Disagreement: ask a 3rd provider if available, otherwise require user confirmation
        val third = routeWithFallback(
            role = ModelRole.VERIFIER,
            prompt = verificationPrompt,
            maxTokens = 256,
            excludedProviders = setOf(primaryProviderId, secondRes.providerId)
        ).getOrNull()

        if (third != null) {
            val (ok3, reason3) = parseApproved(third.text)
            return if (ok3) {
                VerifierOutcome.Approved("${third.providerId} (tie-breaker)")
            } else {
                VerifierOutcome.Rejected(reason3.ifBlank { reason2 }, needsUserConfirmation = true)
            }
        }
        return VerifierOutcome.Rejected(reason2.ifBlank { "Verifier disagreed with primary model" }, needsUserConfirmation = true)
    }

    fun cancelAllPending() {
        providers.forEach { runCatching { it.cancelPending() } }
    }
}
