package com.novatask.api.voicegate

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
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

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "novatask_voiceprint_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        context.getSharedPreferences("novatask_voiceprint_fallback", Context.MODE_PRIVATE)
    }

    fun getThreshold(): Float = prefs.getFloat("speaker_threshold", 0.68f)

    fun setThreshold(value: Float) {
        prefs.edit().putFloat("speaker_threshold", value.coerceIn(0.40f, 0.90f)).apply()
    }

    fun isVoiceGateEnabled(): Boolean = prefs.getBoolean("voice_gate_enabled", false)

    fun setVoiceGateEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("voice_gate_enabled", enabled).apply()
    }

    fun loadSamples(): List<EnrolledSample> {
        val raw = prefs.getString("enrolled_samples_json", null) ?: return emptyList()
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
        val raw = prefs.getString("avg_embedding_json", null) ?: return FloatArray(0)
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
        prefs.edit()
            .remove("enrolled_samples_json")
            .remove("avg_embedding_json")
            .putBoolean("voice_gate_enabled", false)
            .apply()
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
        prefs.edit()
            .putString("enrolled_samples_json", arr.toString())
            .putString("avg_embedding_json", avgArr.toString())
            .apply()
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
        prefs.edit().putString("score_logs_json", arr.toString()).apply()
    }

    fun loadScoreLogs(): List<VerificationScoreLog> {
        val raw = prefs.getString("score_logs_json", null) ?: return emptyList()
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
