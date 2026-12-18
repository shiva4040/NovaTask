package com.novatask.api.voicegate

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.novatask.api.MainActivity
import com.novatask.api.service.NovaAccessibilityService
import com.novatask.api.service.NovaAgentRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight always-listening offline foreground service (microphone type).
 * Uses bounded pre-allocated PCM buffers + VAD so memory stays flat and never OOMs.
 */
class OfflineWakeWordService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var listenJob: Job? = null
    private lateinit var voiceprintStore: EncryptedVoiceprintStore
    private lateinit var stateMachine: VoiceGateStateMachine
    private var fallbackOrb: com.novatask.api.service.NovaOrbOverlay? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        com.novatask.api.data.CrashLogStore.install(applicationContext)
        voiceprintStore = EncryptedVoiceprintStore(applicationContext)
        stateMachine = VoiceGateStateMachine(threshold = voiceprintStore.getThreshold())
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_BIOMETRIC_UNLOCK) {
            stateMachine.onEvent(VoiceGateEvent.BiometricManualUnlock)
            _gateState.value = stateMachine.state
            return START_STICKY
        }

        val notification = buildForegroundNotification("Listening offline for \"Hey Nova\"")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Throwable) {
            stopSelf()
            return START_NOT_STICKY
        }

        startListeningLoop()
        return START_STICKY
    }

    private fun startListeningLoop() {
        if (listenJob?.isActive == true) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return
        }

        listenJob = scope.launch {
            SherpaOnnxBridge.initKeywordSpotter(applicationContext)
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(sampleRate * 2)

            // Bounded pre-allocated 4s buffer (zero ArrayList<Short> boxing / OOM risk)
            val maxUtteranceSamples = sampleRate * 4
            val utteranceBuf = ShortArray(maxUtteranceSamples)
            val frameBuf = ShortArray(1600) // 100ms frames

            while (isActive) {
                while (isActive && commandCaptureActive.get()) {
                    delay(150)
                }
                if (!isActive) break

                val recorder = try {
                    AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf
                    )
                } catch (_: Throwable) {
                    null
                }

                if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                    runCatching { recorder?.release() }
                    delay(400)
                    continue
                }

                var utteranceLen = 0
                var silenceFrames = 0
                runCatching { recorder.startRecording() }
                try {
                    while (isActive && !commandCaptureActive.get()) {
                        val read = recorder.read(frameBuf, 0, frameBuf.size)
                        if (read <= 0) continue

                        val speechNow = SherpaOnnxBridge.isSpeechActive(frameBuf, read)
                        if (speechNow) {
                            val copyLen = read.coerceAtMost(maxUtteranceSamples - utteranceLen)
                            if (copyLen > 0) {
                                System.arraycopy(frameBuf, 0, utteranceBuf, utteranceLen, copyLen)
                                utteranceLen += copyLen
                            }
                            silenceFrames = 0
                            if (utteranceLen >= maxUtteranceSamples) {
                                val pcm = utteranceBuf.copyOf(utteranceLen)
                                utteranceLen = 0
                                processUtterance(pcm, sampleRate)
                            }
                        } else if (utteranceLen > 0) {
                            silenceFrames++
                            if (silenceFrames >= 6) {
                                val pcm = utteranceBuf.copyOf(utteranceLen)
                                utteranceLen = 0
                                silenceFrames = 0
                                processUtterance(pcm, sampleRate)
                            }
                        }
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    // Prevent background crash on audio hardware glitches
                } finally {
                    runCatching { recorder.stop() }
                    runCatching { recorder.release() }
                }
            }
        }
    }

    private fun processUtterance(pcm: ShortArray, sampleRate: Int) {
        try {
            val durationMs = (pcm.size * 1000L) / sampleRate
            val enrolledAvg = voiceprintStore.loadAverageEmbedding()
            if (enrolledAvg.isEmpty()) return

            stateMachine.threshold = voiceprintStore.getThreshold()
            val emb = SherpaOnnxBridge.extractSpeakerEmbedding(pcm)
            val score = SpeakerMath.cosineSimilarity(emb, enrolledAvg)
            val accepted = score >= stateMachine.threshold && durationMs >= stateMachine.minSpeechDurationMs

            voiceprintStore.appendScoreLog(score, accepted, stateMachine.state.name)

            val keyword = SherpaOnnxBridge.detectKeyword(pcm, sampleRate).orEmpty()
            val effect = when {
                keyword.contains("DISCONNECT", ignoreCase = true) ||
                    keyword.contains("BAND_KARO", ignoreCase = true) ->
                    stateMachine.onEvent(VoiceGateEvent.DisconnectPhraseDetected(keyword, score, durationMs))
                stateMachine.state == VoiceGateState.LISTENING_FOR_COMMAND -> {
                    if (accepted) {
                        captureAndRunCommand()
                    }
                    VoiceGateEffect.None
                }
                keyword.contains("HEY_NOVA", ignoreCase = true) ||
                    SherpaOnnxBridge.lastInitError != null ||
                    !SherpaOnnxBridge.hasBundledModels(applicationContext) ->
                    stateMachine.onEvent(VoiceGateEvent.WakeWordDetected(score, durationMs))
                else -> VoiceGateEffect.None
            }
            _gateState.value = stateMachine.state

            when (effect) {
                is VoiceGateEffect.Activated -> {
                    commandCaptureActive.set(true)
                    updateForegroundText("Owner verified • Listening for command")
                    val a11y = NovaAccessibilityService.instance
                    if (a11y != null) {
                        a11y.activateOrbVoice()
                    } else if (android.provider.Settings.canDrawOverlays(applicationContext)) {
                        mainHandler.post {
                            val orb = fallbackOrb ?: com.novatask.api.service.NovaOrbOverlay(applicationContext).also {
                                fallbackOrb = it
                            }
                            orb.show()
                            orb.activateFromWakeWord()
                        }
                    }
                    NovaAgentRunner.get(applicationContext).speakDirect("Haan, boliye?", queue = false)
                }
                is VoiceGateEffect.Disconnected -> {
                    commandCaptureActive.set(false)
                    updateForegroundText("Disconnected by owner")
                    NovaAccessibilityService.instance?.hideOrb()
                    mainHandler.post { runCatching { fallbackOrb?.hide() } }
                    NovaAgentRunner.get(applicationContext).speakDirect("Disconnected.", queue = false)
                }
                is VoiceGateEffect.ForwardCommand -> {
                    val text = effect.text
                    val runner = NovaAgentRunner.get(applicationContext)
                    when {
                        SpeakerMath.isMutePhrase(text) -> runner.setMuted(true)
                        SpeakerMath.isUnmutePhrase(text) -> {
                            runner.setMuted(false)
                            runner.speakDirect("Unmuted.", queue = false)
                        }
                        else -> runner.startTask(text)
                    }
                }
                is VoiceGateEffect.TriggerManualUnlockFallback -> showBiometricFallbackNotification()
                is VoiceGateEffect.SilentlyIgnored, VoiceGateEffect.None -> Unit
            }
        } catch (_: Throwable) {
            // Keep service alive cleanly
        }
    }

    private fun captureAndRunCommand() {
        commandCaptureActive.set(true)
        mainHandler.post {
            try {
                if (!SpeechRecognizer.isRecognitionAvailable(applicationContext)) {
                    commandCaptureActive.set(false)
                    return@post
                }
                val sr = SpeechRecognizer.createSpeechRecognizer(applicationContext)
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) {
                        runCatching { sr.destroy() }
                        commandCaptureActive.set(false)
                    }
                    override fun onResults(results: android.os.Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                        runCatching { sr.destroy() }
                        commandCaptureActive.set(false)
                        if (spoken.isNotEmpty()) {
                            if (SpeakerMath.isDisconnectPhrase(spoken)) {
                                stateMachine.onEvent(VoiceGateEvent.DisconnectPhraseDetected(spoken, 1.0f, 1500L))
                                _gateState.value = stateMachine.state
                                updateForegroundText("Disconnected by owner")
                            } else {
                                NovaAgentRunner.get(applicationContext).startTask(spoken)
                            }
                        }
                    }
                    override fun onPartialResults(partialResults: android.os.Bundle?) {}
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                sr.startListening(intent)
            } catch (_: Throwable) {
                commandCaptureActive.set(false)
            }
        }
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "NovaTask Offline Voice Gate", NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(FALLBACK_CHANNEL_ID, "NovaTask Security Unlock", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    private fun buildForegroundNotification(text: String) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NovaTask Offline Voice Gate")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

    private fun updateForegroundText(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildForegroundNotification(text))
    }

    private fun showBiometricFallbackNotification() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("extra_biometric_unlock", true)
        }
        val pi = PendingIntent.getActivity(
            this,
            91,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, FALLBACK_CHANNEL_ID)
            .setContentTitle("Voice not recognized twice")
            .setContentText("Tap to unlock manually with fingerprint or PIN")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(FALLBACK_NOTIF_ID, notif)
    }

    override fun onDestroy() {
        activeInstance = null
        mainHandler.post { runCatching { fallbackOrb?.hide() }; fallbackOrb = null }
        listenJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "novatask_voice_gate"
        const val FALLBACK_CHANNEL_ID = "novatask_voice_unlock"
        const val NOTIF_ID = 7001
        const val FALLBACK_NOTIF_ID = 7002
        const val ACTION_BIOMETRIC_UNLOCK = "com.novatask.api.BIOMETRIC_UNLOCK"

        private val _gateState = MutableStateFlow(VoiceGateState.SLEEPING)
        val gateState = _gateState.asStateFlow()

        private val commandCaptureActive = AtomicBoolean(false)

        @Volatile
        private var activeInstance: OfflineWakeWordService? = null

        fun setCommandCaptureActive(active: Boolean) {
            commandCaptureActive.set(active)
            if (!active) {
                activeInstance?.let { svc ->
                    svc.stateMachine.resetToSleeping()
                    _gateState.value = VoiceGateState.SLEEPING
                    svc.updateForegroundText("Listening offline for \"Hey Nova\"")
                }
            }
        }
    }
}
