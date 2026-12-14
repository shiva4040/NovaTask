package com.novatask.api.planner

import com.novatask.api.data.ScreenNode
import java.security.MessageDigest

enum class StepStatus {
    PENDING,
    RUNNING,
    DONE,
    FAILED,
    SKIPPED
}

data class AtomicPlanStep(
    val stepNumber: Int,
    val description: String,
    val actionType: String,
    val target: String = "",
    val text: String = "",
    val direction: String = "up",
    val successCheck: String,
    val isRisky: Boolean = false
)

data class TrackedStep(
    val step: AtomicPlanStep,
    var status: StepStatus = StepStatus.PENDING,
    var retries: Int = 0,
    var lastError: String = ""
)

data class TaskExecutionState(
    val goal: String,
    val steps: MutableList<TrackedStep> = mutableListOf(),
    var currentStepIndex: Int = 0,
    val screenFingerprints: MutableList<String> = mutableListOf(),
    val completedSummaries: MutableList<String> = mutableListOf(),
    val startedAtMs: Long = System.currentTimeMillis(),
    var totalStepsExecuted: Int = 0
) {
    fun currentStep(): TrackedStep? = steps.getOrNull(currentStepIndex)
    fun doneSummaryText(): String =
        if (completedSummaries.isEmpty()) "None yet" else completedSummaries.joinToString("; ")
}

object ScreenFingerprint {
    fun compute(packageName: String, nodes: List<ScreenNode>): String {
        val raw = buildString {
            append(packageName)
            append('|')
            nodes.take(60).forEach { n ->
                if (n.text.isNotBlank() || n.desc.isNotBlank() || n.id.isNotBlank() || n.clickable) {
                    append(n.id).append(':').append(n.text.take(40)).append(':').append(n.desc.take(30)).append(';')
                }
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    fun compactUiTree(nodes: List<ScreenNode>, maxNodes: Int = 60): String {
        return nodes.asSequence()
            .filter { it.clickable || it.editable || it.scrollable || it.text.isNotBlank() || it.desc.isNotBlank() }
            .take(maxNodes)
            .joinToString("\n") { n ->
                val label = n.text.ifBlank { n.desc }.ifBlank { n.id }.take(60)
                val flags = buildList {
                    if (n.clickable) add("tap")
                    if (n.editable) add("edit")
                    if (n.scrollable) add("scroll")
                }.joinToString(",")
                "[#${n.index}] ${n.role} \"$label\" ($flags) @${n.cx},${n.cy}"
            }
    }
}

object RepeatDetector {
    fun isRepeatedAction(
        recentActions: List<String>,
        currentActionKey: String
    ): Boolean {
        return recentActions.lastOrNull() == currentActionKey
    }

    fun isScreenStuck(fingerprints: List<String>, threshold: Int = 3): Boolean {
        if (fingerprints.size < threshold) return false
        val last = fingerprints.last()
        return fingerprints.takeLast(threshold).all { it == last }
    }
}

object RiskyActionGuard {
    private val riskyRegex = Regex(
        "\\b(send|pay|payment|transfer|delete|remove|uninstall|purchase|buy|order|erase|reset|bhejo|payment|delete)\\b",
        RegexOption.IGNORE_CASE
    )

    fun isRisky(actionType: String, description: String, target: String, text: String): Boolean {
        if (actionType.lowercase() == "open_settings") return true
        val combined = "$description $target $text"
        return riskyRegex.containsMatchIn(combined)
    }
}

object SuccessVerifier {
    private val nonMutatingActions = setOf("wait", "read", "done")

    fun didStepSucceed(
        step: AtomicPlanStep,
        prevFingerprint: String,
        newFingerprint: String,
        visibleText: String,
        actionObservation: String
    ): Boolean {
        if (actionObservation.startsWith("Could not find") ||
            actionObservation.startsWith("No editable field") ||
            actionObservation.startsWith("Failed")
        ) {
            return false
        }
        val act = step.actionType.lowercase()
        val screenChanged = prevFingerprint.isNotBlank() && prevFingerprint != newFingerprint
        if (act !in nonMutatingActions && !screenChanged && act != "input_text") {
            return false
        }
        val checkKeywords = step.successCheck.lowercase()
            .split(Regex("[^a-z0-9\\u0900-\\u097F]+"))
            .filter { it.length >= 4 && it !in setOf("should", "visible", "screen", "appears", "opened", "button") }
        if (checkKeywords.isEmpty()) return screenChanged || act in nonMutatingActions
        val hay = "$visibleText $actionObservation".lowercase()
        return screenChanged || checkKeywords.any { hay.contains(it) }
    }
}
