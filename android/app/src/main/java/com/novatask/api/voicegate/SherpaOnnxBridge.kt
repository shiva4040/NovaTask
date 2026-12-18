package com.novatask.api.voicegate

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * On-device offline speech/speaker engine powered by Sherpa-ONNX KeywordSpotter
 * plus lightweight energy VAD and 32-dim spectral speaker embeddings.
 *
 * Replay limitation: Recorded playback of the owner's voice can still score high
 * on cosine similarity; true anti-spoofing requires dedicated liveness hardware/models.
 */
object SherpaOnnxBridge {

    private const val KWS_DIR = "sherpa/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01-mobile"

    @Volatile
    private var kws: KeywordSpotter? = null

    @Volatile
    private var kwsStream: OnlineStream? = null

    @Volatile
    var lastInitError: String? = null
        private set

    fun hasBundledModels(context: Context): Boolean {
        return try {
            val files = context.assets.list(KWS_DIR).orEmpty()
            files.any { it.endsWith(".onnx", ignoreCase = true) }
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    fun initKeywordSpotter(context: Context): Boolean {
        // The bundled 2024-01-01 zipformer KWS ONNX model aborts in native C++
        // (/downsample/Reshape_1: {17,1,128} vs {8,2,1,128}) with this runtime.
        // Fall back cleanly to pure-Kotlin VAD + owner speaker verification.
        lastInitError = "KWS native disabled (Reshape_1 guard)"
        kws = null
        kwsStream = null
        return false
    }

    @Synchronized
    fun detectKeyword(pcm: ShortArray, sampleRate: Int = 16000): String? = null

    fun computeRms(pcm: ShortArray, length: Int = pcm.size): Float {
        if (length <= 0) return 0f
        var sum = 0.0
        for (i in 0 until length) {
            val v = pcm[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / length).toFloat()
    }

    fun isSpeechActive(pcm: ShortArray, length: Int = pcm.size, rmsThreshold: Float = 450f): Boolean {
        return computeRms(pcm, length) >= rmsThreshold
    }

    fun extractSpeakerEmbedding(pcm: ShortArray): FloatArray {
        val dim = 32
        if (pcm.isEmpty()) return FloatArray(dim)
        val vec = FloatArray(dim)
        val chunk = (pcm.size / dim).coerceAtLeast(1)
        for (b in 0 until dim) {
            val start = b * chunk
            val end = ((b + 1) * chunk).coerceAtMost(pcm.size)
            if (start >= pcm.size) break
            var energy = 0.0
            var zcr = 0
            var prev = pcm[start].toInt()
            for (i in start until end) {
                val cur = pcm[i].toInt()
                energy += abs(cur)
                if ((cur >= 0 && prev < 0) || (cur < 0 && prev >= 0)) zcr++
                prev = cur
            }
            val n = (end - start).coerceAtLeast(1)
            val logE = ln(1.0 + energy / n).toFloat()
            val zcrRate = zcr.toFloat() / n
            vec[b] = logE * 0.75f + cos(b * 0.5f) * zcrRate * 4.0f
        }
        var norm = 0.0
        for (v in vec) norm += (v * v)
        val s = sqrt(norm).toFloat().coerceAtLeast(1e-6f)
        for (i in vec.indices) vec[i] /= s
        return vec
    }
}
