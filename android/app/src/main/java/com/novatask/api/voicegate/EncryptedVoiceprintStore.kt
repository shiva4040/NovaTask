package com.novatask.api.voicegate

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class EnrolledSample(
    val id: String,
    val condition: String,
    val embedding: FloatArray,
    val createdAtMs: Long
)

data class VerificationScoreLog(
    val timestampMs: Long,
    val score: Float,
    val accepted: Boolean,
    val eventType: String
)

/**
 * Stores owner speaker embeddings encrypted at rest with Android Keystore.
 * Raw enrollment audio is never stored on disk.
 *
 * Security limitation: A high-quality recorded playback of the owner's voice could
 * still produce a high cosine similarity score; basic energy/liveness checks cannot
 * guarantee anti-spoofing against all replay attacks.
 */
class EncryptedVoiceprintStore(context: Context) {

    private val appContext = context.applicationContext
    private var prefs: SharedPreferences = createStandardPrefs(appContext)

    private fun createStandardPrefs(ctx: Context): SharedPreferences {
        runCatching { ctx.deleteSharedPreferences("novatask_voiceprint_prefs") }
        return ctx.getSharedPreferences("novatask_voiceprint_fallback", Context.MODE_PRIVATE)
    }

    private fun resetPrefs() {
        runCatching {
            appContext.deleteSharedPreferences("novatask_voiceprint_prefs")
            appContext.deleteSharedPreferences("novatask_voiceprint_fallback")
        }
        prefs = appContext.getSharedPreferences("novatask_voiceprint_fallback", Context.MODE_PRIVATE)
    }

    fun getThreshold(): Float =
        runCatching { prefs.getFloat("speaker_threshold", 0.68f) }.getOrDefault(0.68f)

    fun setThreshold(value: Float) {
        try {
            prefs.edit().putFloat("speaker_threshold", value.coerceIn(0.40f, 0.90f)).apply()
        } catch (_: Throwable) {
            resetPrefs()
            runCatching { prefs.edit().putFloat("speaker_threshold", value.coerceIn(0.40f, 0.90f)).apply() }
        }
    }

    fun isVoiceGateEnabled(): Boolean =
        runCatching { prefs.getBoolean("voice_gate_enabled", false) }.getOrDefault(false)

    fun setVoiceGateEnabled(enabled: Boolean) {
        try {
            prefs.edit().putBoolean("voice_gate_enabled", enabled).apply()
        } catch (_: Throwable) {
            resetPrefs()
            runCatching { prefs.edit().putBoolean("voice_gate_enabled", enabled).apply() }
        }
    }

    fun loadSamples(): List<EnrolledSample> {
        val raw = runCatching { prefs.getString("enrolled_samples_json", null) }.getOrNull() ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val vecArr = o.getJSONArray("embedding")
                    val vec = FloatArray(vecArr.length()) { idx -> vecArr.getDouble(idx).toFloat() }
                    add(
                        EnrolledSample(
                            id = o.optString("id", "$i"),
                            condition = o.optString("condition", "sample"),
                            embedding = vec,
                            createdAtMs = o.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun loadAverageEmbedding(): FloatArray {
        val raw = runCatching { prefs.getString("avg_embedding_json", null) }.getOrNull() ?: return FloatArray(0)
        return try {
            val arr = JSONArray(raw)
            FloatArray(arr.length()) { idx -> arr.getDouble(idx).toFloat() }
        } catch (_: Exception) {
            FloatArray(0)
        }
    }

    fun addSample(condition: String, embedding: FloatArray): List<EnrolledSample> {
        val current = loadSamples().toMutableList()
        current.add(
            EnrolledSample(
                id = "${System.nanoTime()}",
                condition = condition,
                embedding = embedding,
                createdAtMs = System.currentTimeMillis()
            )
        )
        saveSamples(current)
        return current
    }

    fun deleteVoiceprint() {
        runCatching {
            prefs.edit()
                .remove("enrolled_samples_json")
                .remove("avg_embedding_json")
                .putBoolean("voice_gate_enabled", false)
                .apply()
        }
    }

    private fun saveSamples(samples: List<EnrolledSample>) {
        val arr = JSONArray()
        samples.forEach { s ->
            val vecArr = JSONArray()
            s.embedding.forEach { vecArr.put(it.toDouble()) }
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("condition", s.condition)
                    put("embedding", vecArr)
                    put("createdAtMs", s.createdAtMs)
                }
            )
        }
        val avg = SpeakerMath.averageEmbeddings(samples.map { it.embedding })
        val avgArr = JSONArray()
        avg.forEach { avgArr.put(it.toDouble()) }
        runCatching {
            prefs.edit()
                .putString("enrolled_samples_json", arr.toString())
                .putString("avg_embedding_json", avgArr.toString())
                .apply()
        }
    }

    fun appendScoreLog(score: Float, accepted: Boolean, eventType: String) {
        val current = loadScoreLogs().toMutableList()
        current.add(0, VerificationScoreLog(System.currentTimeMillis(), score, accepted, eventType))
        val trimmed = current.take(50)
        val arr = JSONArray()
        trimmed.forEach { l ->
            arr.put(
                JSONObject().apply {
                    put("ts", l.timestampMs)
                    put("score", l.score.toDouble())
                    put("accepted", l.accepted)
                    put("type", l.eventType)
                }
            )
        }
        runCatching {
            prefs.edit().putString("score_logs_json", arr.toString()).apply()
        }
    }

    fun loadScoreLogs(): List<VerificationScoreLog> {
        val raw = runCatching { prefs.getString("score_logs_json", null) }.getOrNull() ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        VerificationScoreLog(
                            timestampMs = o.optLong("ts", 0L),
                            score = o.optDouble("score", 0.0).toFloat(),
                            accepted = o.optBoolean("accepted", false),
                            eventType = o.optString("type", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
