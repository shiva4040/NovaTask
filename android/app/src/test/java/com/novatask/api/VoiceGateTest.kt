package com.novatask.api.voicegate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceGateTest {

    @Test
    fun `cosine similarity and average embeddings work accurately`() {
        val owner1 = floatArrayOf(1f, 0f, 0f, 0.2f)
        val owner2 = floatArrayOf(0.95f, 0.05f, 0f, 0.22f)
        val other = floatArrayOf(0f, 1f, 0.3f, 0f)

        val avg = SpeakerMath.averageEmbeddings(listOf(owner1, owner2))
        val ownerScore = SpeakerMath.cosineSimilarity(owner1, avg)
        val otherScore = SpeakerMath.cosineSimilarity(other, avg)

        assertTrue(ownerScore > 0.95f)
        assertTrue(otherScore < 0.25f)
    }

    @Test
    fun `state machine transitions sleeping to listening to disconnected and triggers fallback on two rejects`() {
        val sm = VoiceGateStateMachine(threshold = 0.70f, minSpeechDurationMs = 1000L)
        assertEquals(VoiceGateState.SLEEPING, sm.state)

        // Too short (<1000ms) is silently ignored
        val shortEff = sm.onEvent(VoiceGateEvent.WakeWordDetected(0.90f, 400L))
        assertTrue(shortEff is VoiceGateEffect.SilentlyIgnored)
        assertEquals(VoiceGateState.SLEEPING, sm.state)

        // Two unauthorized attempts trigger biometric fallback
        val rej1 = sm.onEvent(VoiceGateEvent.WakeWordDetected(0.30f, 1500L))
        assertTrue(rej1 is VoiceGateEffect.SilentlyIgnored)
        val rej2 = sm.onEvent(VoiceGateEvent.WakeWordDetected(0.35f, 1500L))
        assertTrue(rej2 is VoiceGateEffect.TriggerManualUnlockFallback)

        // Valid owner wake word activates
        val ok = sm.onEvent(VoiceGateEvent.WakeWordDetected(0.85f, 1500L))
        assertTrue(ok is VoiceGateEffect.Activated)
        assertEquals(VoiceGateState.LISTENING_FOR_COMMAND, sm.state)

        // Non-owner command during active session is silently ignored
        val imposterCmd = sm.onEvent(VoiceGateEvent.CommandUtterance("Send money", 0.25f, 1800L))
        assertTrue(imposterCmd is VoiceGateEffect.SilentlyIgnored)

        // Owner Hindi disconnect phrase transitions to DISCONNECTED_BY_USER
        val disc = sm.onEvent(VoiceGateEvent.CommandUtterance("Nova band karo", 0.88f, 1500L))
        assertTrue(disc is VoiceGateEffect.Disconnected)
        assertEquals(VoiceGateState.DISCONNECTED_BY_USER, sm.state)
    }

    @Test
    fun `calibration reports low FAR and FRR on separated owner vs imposter scores`() {
        val ownerScores = listOf(0.82f, 0.79f, 0.85f, 0.76f, 0.88f)
        val imposterScores = listOf(0.22f, 0.31f, 0.40f, 0.19f, 0.35f)
        val cal = SpeakerMath.calibrateThreshold(ownerScores, imposterScores)

        assertTrue(cal.suggestedThreshold in 0.40f..0.78f)
        assertEquals(0f, cal.falseAcceptRate, 0.001f)
        assertEquals(0f, cal.falseRejectRate, 0.001f)
    }
}
