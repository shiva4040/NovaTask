package com.novatask.api.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Natural bilingual (Hindi + English) TTS & STT helper for NovaTask.
 */
class NovaVoiceManager(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null

    @Volatile
    var isMuted: Boolean = false

    private val _isSpeakingFlow = MutableStateFlow(false)
    val isSpeakingFlow = _isSpeakingFlow.asStateFlow()

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _isSpeakingFlow.value = true
                    }
                    override fun onDone(utteranceId: String?) {
                        _isSpeakingFlow.value = false
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _isSpeakingFlow.value = false
                    }
                    override fun onError(utteranceId: String?, errorCode: Int) {
                        _isSpeakingFlow.value = false
                    }
                })
                selectWarmVoice(Locale("hi", "IN"))
            }
        }
    }

    private fun selectWarmVoice(preferred: Locale) {
        val engine = tts ?: return
        val result = engine.setLanguage(preferred)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale("en", "IN"))
        }
        runCatching {
            val voices = engine.voices.orEmpty().filter { it.locale.language == preferred.language }
            val best = voices.firstOrNull { v ->
                v.isNetworkConnectionRequired && (v.name.contains("network", true) || v.name.contains("neural", true) || v.name.contains("wavenet", true))
            } ?: voices.firstOrNull { it.isNetworkConnectionRequired }
                ?: voices.firstOrNull { !it.features.contains("notInstalled") }
                ?: voices.firstOrNull()
            if (best != null) engine.voice = best
            engine.setSpeechRate(1.0f)
            engine.setPitch(0.98f)
        }
    }

    fun speak(text: String, queue: Boolean = true) {
        if (isMuted || !ttsReady || text.isBlank()) return
        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        selectWarmVoice(if (hasDevanagari) Locale("hi", "IN") else Locale("en", "IN"))
        val mode = if (queue) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        tts?.speak(text, mode, params, "novatask_${System.nanoTime()}")
    }

    fun stopSpeaking() {
        _isSpeakingFlow.value = false
        tts?.stop()
    }

    fun startListening(
        onPartial: (String) -> Unit,
        onResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        stopListening()
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            onError("Speech recognition unavailable on this device")
            return
        }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                onError("Mic error ($error)")
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val first = list?.firstOrNull()?.trim().orEmpty()
                if (first.isNotEmpty()) onPartial(first)
            }

            override fun onResults(results: Bundle?) {
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val first = list?.firstOrNull()?.trim().orEmpty()
                onResult(first)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 850L)
        }
        recognizer.startListening(intent)
    }

    fun stopListening() {
        runCatching {
            speechRecognizer?.stopListening()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
    }

    fun release() {
        stopListening()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }
}
