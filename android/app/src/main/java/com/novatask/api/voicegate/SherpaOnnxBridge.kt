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
        if (kws != null) return true
        return try {
            val cfg = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = "$KWS_DIR/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                        decoder = "$KWS_DIR/decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
                        joiner = "$KWS_DIR/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
                    ),
                    tokens = "$KWS_DIR/tokens.txt",
                    numThreads = 1,
                    modelType = "zipformer2"
                ),
                keywordsFile = "$KWS_DIR/keywords.txt"
            )
            val spotter = KeywordSpotter(context.assets, cfg)
            kws = spotter
            kwsStream = spotter.createStream()
            lastInitError = null
            true
        } catch (t: Throwable) {
            lastInitError = t.message ?: t.javaClass.simpleName
            kws = null
            kwsStream = null
            false
        }
    }

    @Synchronized
    fun detectKeyword(pcm: ShortArray, sampleRate: Int = 16000): String? {
        if (pcm.isEmpty()) return null
        val spotter = kws ?: return null
        val stream = kwsStream ?: return null
        return try {
            // Pad to a clean 320ms boundary + 400ms tail silence so Zipformer downsample
            // never receives an odd frame count (e.g. 17 -> {8,2,1,128} OrtException).
            val block = (sampleRate / 10) * 4 // 400ms = 6400 samples
            val paddedLen = (((pcm.size + block - 1) / block) * block) + block
            val floats = FloatArray(paddedLen)
            for (i in pcm.indices) {
                floats[i] = pcm[i] / 32768.0f
            }
            stream.acceptWaveform(floats, sampleRate)
            stream.inputFinished()
            while (spotter.isReady(stream)) {
                spotter.decode(stream)
            }
            val res = spotter.getResult(stream).keyword.trim()
            res.ifEmpty { null }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { spotter.reset(stream) }
        }
    }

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
