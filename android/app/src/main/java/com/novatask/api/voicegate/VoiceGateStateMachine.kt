package com.novatask.api.voicegate

import kotlin.math.sqrt

enum class VoiceGateState {
    SLEEPING,
    LISTENING_FOR_COMMAND,
    DISCONNECTED_BY_USER
}

sealed interface VoiceGateEvent {
    data class WakeWordDetected(val speakerScore: Float, val durationMs: Long) : VoiceGateEvent
    data class DisconnectPhraseDetected(val phrase: String, val speakerScore: Float, val durationMs: Long) : VoiceGateEvent
    data class CommandUtterance(val text: String, val speakerScore: Float, val durationMs: Long) : VoiceGateEvent
    data object BiometricManualUnlock : VoiceGateEvent
}

sealed interface VoiceGateEffect {
    data object None : VoiceGateEffect
    data object Activated : VoiceGateEffect
    data object Disconnected : VoiceGateEffect
    data class ForwardCommand(val text: String) : VoiceGateEffect
    data class SilentlyIgnored(val reason: String) : VoiceGateEffect
    data class TriggerManualUnlockFallback(val consecutiveRejects: Int) : VoiceGateEffect
}

data class CalibrationResult(
    val suggestedThreshold: Float,
    val falseAcceptRate: Float,
    val falseRejectRate: Float
)

object SpeakerMath {
    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val va = a[i].toDouble()
            val vb = b[i].toDouble()
            dot += va * vb
            normA += va * va
            normB += vb * vb
        }
        val denom = sqrt(normA) * sqrt(normB)
        if (denom <= 1e-9) return 0f
        return (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    fun averageEmbeddings(samples: List<FloatArray>): FloatArray {
        if (samples.isEmpty()) return FloatArray(0)
        val dim = samples.first().size
        val sum = FloatArray(dim)
        var count = 0
        samples.forEach { emb ->
            if (emb.size == dim) {
                for (i in 0 until dim) sum[i] += emb[i]
                count++
            }
        }
        if (count == 0) return FloatArray(0)
        for (i in 0 until dim) sum[i] /= count.toFloat()
        return sum
    }

    fun calibrateThreshold(ownerScores: List<Float>, imposterScores: List<Float>): CalibrationResult {
        if (ownerScores.isEmpty() || imposterScores.isEmpty()) {
            return CalibrationResult(0.68f, 0f, 0f)
        }
        var bestT = 0.68f
        var bestErr = Float.MAX_VALUE
        var bestFar = 0f
        var bestFrr = 0f
        var t = 0.40f
        while (t <= 0.90f) {
            val far = imposterScores.count { it >= t }.toFloat() / imposterScores.size
            val frr = ownerScores.count { it < t }.toFloat() / ownerScores.size
            val combined = far * 1.2f + frr
            if (combined < bestErr) {
                bestErr = combined
                bestT = t
                bestFar = far
                bestFrr = frr
            }
            t += 0.02f
        }
        return CalibrationResult(
            suggestedThreshold = ((bestT * 100).toInt() / 100f),
            falseAcceptRate = bestFar,
            falseRejectRate = bestFrr
        )
    }

    fun isDisconnectPhrase(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower.contains("nova disconnect") ||
            lower.contains("nova band karo") ||
            lower.contains("नोवा बंद करो") ||
            lower.contains("नोवा डिस्कनेक्ट")
    }

    fun isWakePhrase(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower.contains("hey nova") || lower.contains("हे नोवा")
    }

    fun isMutePhrase(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower == "mute" || lower.contains("mute voice") || lower.contains("mute yourself") ||
            lower.contains("म्यूट करो") || lower.contains("आवाज़ बंद") || lower.contains("chup ho")
    }

    fun isUnmutePhrase(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower == "unmute" || lower.contains("unmute voice") ||
            lower.contains("अनम्यूट") || lower.contains("म्यूट खोल") ||
            lower.contains("आवाज़ चालू") || lower.contains("mute khol")
    }
}

class VoiceGateStateMachine(
    var threshold: Float = 0.68f,
    val minSpeechDurationMs: Long = 350L
) {
    var state: VoiceGateState = VoiceGateState.SLEEPING
        private set
    var consecutiveRejects: Int = 0
        private set

    fun resetToSleeping() {
        state = VoiceGateState.SLEEPING
        consecutiveRejects = 0
    }

    fun onEvent(event: VoiceGateEvent): VoiceGateEffect {
        return when (event) {
            is VoiceGateEvent.BiometricManualUnlock -> {
                consecutiveRejects = 0
                state = VoiceGateState.LISTENING_FOR_COMMAND
                VoiceGateEffect.Activated
            }
            is VoiceGateEvent.WakeWordDetected -> {
                if (event.durationMs < minSpeechDurationMs) {
                    return VoiceGateEffect.SilentlyIgnored("Utterance too short (${event.durationMs}ms < ${minSpeechDurationMs}ms)")
                }
                if (event.speakerScore >= threshold) {
                    consecutiveRejects = 0
                    state = VoiceGateState.LISTENING_FOR_COMMAND
                    VoiceGateEffect.Activated
                } else {
                    consecutiveRejects++
                    if (consecutiveRejects >= 2) {
                        VoiceGateEffect.TriggerManualUnlockFallback(consecutiveRejects)
                    } else {
                        VoiceGateEffect.SilentlyIgnored("Speaker score ${event.speakerScore} < $threshold")
                    }
                }
            }
            is VoiceGateEvent.DisconnectPhraseDetected -> {
                if (state != VoiceGateState.LISTENING_FOR_COMMAND) {
                    return VoiceGateEffect.SilentlyIgnored("Not listening")
                }
                if (event.speakerScore >= threshold && event.durationMs >= minSpeechDurationMs) {
                    consecutiveRejects = 0
                    state = VoiceGateState.DISCONNECTED_BY_USER
                    VoiceGateEffect.Disconnected
                } else {
                    VoiceGateEffect.SilentlyIgnored("Unauthorized disconnect attempt")
                }
            }
            is VoiceGateEvent.CommandUtterance -> {
                if (state != VoiceGateState.LISTENING_FOR_COMMAND) {
                    return VoiceGateEffect.SilentlyIgnored("Gate is $state")
                }
                if (event.durationMs < minSpeechDurationMs) {
                    return VoiceGateEffect.SilentlyIgnored("Command too short")
                }
                if (event.speakerScore < threshold) {
                    consecutiveRejects++
                    return if (consecutiveRejects >= 2) {
                        VoiceGateEffect.TriggerManualUnlockFallback(consecutiveRejects)
                    } else {
                        VoiceGateEffect.SilentlyIgnored("Speaker mismatch on command")
                    }
                }
                consecutiveRejects = 0
                if (SpeakerMath.isDisconnectPhrase(event.text)) {
                    state = VoiceGateState.DISCONNECTED_BY_USER
                    VoiceGateEffect.Disconnected
                } else {
                    VoiceGateEffect.ForwardCommand(event.text)
                }
            }
        }
    }
}
