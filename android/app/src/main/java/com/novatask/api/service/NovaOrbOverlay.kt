package com.novatask.api.service

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.novatask.api.MainActivity
import com.novatask.api.voicegate.SherpaOnnxBridge
import com.novatask.api.voicegate.SpeakerMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class NovaOrbOverlay(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val runner by lazy { NovaAgentRunner.get(context) }
    private val orbPrefs = context.getSharedPreferences("novatask_orb_prefs", Context.MODE_PRIVATE)
    private var isDocked = false
    private val autoDockRunnable = Runnable { dockToNearestEdge() }

    private var containerView: LinearLayout? = null
    private var expandedBar: LinearLayout? = null
    private var stepPill: TextView? = null
    private var collapsedOrb: AuroraFogOrbView? = null
    private var centerPillOrb: AuroraFogOrbView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var micIconView: VectorCircleButton? = null
    private var muteIconView: VectorCircleButton? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var voiceActive = false
    @Volatile
    private var explicitlyShown = false
    private val voiceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var bargeInJob: Job? = null

    fun show() {
        val isA11y = context is AccessibilityService
        if (!isA11y && !Settings.canDrawOverlays(context)) return
        explicitlyShown = true
        mainHandler.post {
            if (containerView != null) {
                containerView?.alpha = 1f
                containerView?.visibility = View.VISIBLE
                return@post
            }
            val density = context.resources.displayMetrics.density
            val orbSize = (60 * density).toInt()
            val circleSize = (42 * density).toInt()

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }

            val pillBg = GradientDrawable().apply {
                setColor(Color.argb(235, 14, 14, 20))
                cornerRadius = 16 * density
                setStroke((1 * density).toInt(), Color.argb(130, 96, 165, 250))
            }

            val pill = TextView(context).apply {
                textSize = 12f
                setTextColor(Color.WHITE)
                setPadding((12 * density).toInt(), (5 * density).toInt(), (12 * density).toInt(), (5 * density).toInt())
                background = pillBg
                visibility = View.GONE
                maxWidth = (240 * density).toInt()
                setSingleLine(true)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * density).toInt() }
            }

            val barBg = GradientDrawable().apply {
                setColor(Color.argb(235, 13, 16, 28))
                cornerRadius = 32 * density
                setStroke((1 * density).toInt(), Color.argb(75, 255, 255, 255))
            }

            // Simple, fixed-width 3-button Gemini bar: (Mic) [ Gemini Glow Pill ] (X)
            val bar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = barBg
                clipChildren = false
                clipToPadding = false
                setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
                visibility = View.GONE
            }

            fun addCircleButton(icon: IconType, marginLeftDp: Int = 10, onClick: () -> Unit): VectorCircleButton {
                return VectorCircleButton(context, icon).apply {
                    layoutParams = LinearLayout.LayoutParams(circleSize, circleSize).apply {
                        leftMargin = (marginLeftDp * density).toInt()
                    }
                    setOnClickListener {
                        it.playSoundEffect(SoundEffectConstants.CLICK)
                        onClick()
                    }
                }
            }

            val micBtn = addCircleButton(IconType.MIC, marginLeftDp = 0) {
                if (voiceActive) {
                    stopVoiceMode()
                } else {
                    startVoiceMode()
                }
            }

            val muteBtn = addCircleButton(IconType.MUTE, marginLeftDp = 6) {
                val muted = runner.toggleMute()
                refreshControlStyles(muted)
                if (muted) {
                    runCatching { speechRecognizer?.cancel() }
                    updateStep("🔇 Muted")
                } else {
                    runner.speakDirect("Unmuted.", queue = false)
                    if (voiceActive) listenNextLoop(600L)
                }
            }.apply {
                visibility = View.GONE
            }

            val centerGlowPill = AuroraFogOrbView(context, isPill = true).apply {
                layoutParams = LinearLayout.LayoutParams((116 * density).toInt(), (44 * density).toInt()).apply {
                    leftMargin = (8 * density).toInt()
                    rightMargin = (8 * density).toInt()
                }
                setOnClickListener {
                    it.playSoundEffect(SoundEffectConstants.CLICK)
                    if (voiceActive) stopVoiceMode() else startVoiceMode()
                }
            }

            val closeBtn = addCircleButton(IconType.CLOSE, marginLeftDp = 0) {
                stopVoiceMode()
                if (runner.isRunning.value) runner.stopTask(announce = true)
                toggleBar(false)
            }

            bar.addView(micBtn)
            bar.addView(muteBtn)
            bar.addView(centerGlowPill)
            bar.addView(closeBtn)

            val orb = AuroraFogOrbView(context, isPill = false).apply {
                layoutParams = LinearLayout.LayoutParams(orbSize, orbSize)
            }

            container.addView(pill)
            container.addView(bar)
            container.addView(orb)

            val type = when {
                isA11y && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 ->
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else -> {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }
            }

            if (!orbPrefs.getBoolean("orb_v209_clean", false)) {
                orbPrefs.edit().putInt("orb_x", 0).putBoolean("orb_v209_clean", true).apply()
            }
            val halfScreen = context.resources.displayMetrics.widthPixels / 2
            val maxOrbX = (halfScreen - (42 * density)).toInt().coerceAtLeast(0)
            val savedX = orbPrefs.getInt("orb_x", 0).coerceIn(-maxOrbX, maxOrbX)
            val savedY = orbPrefs.getInt("orb_y", (28 * density).toInt()).coerceAtLeast(0)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                x = savedX
                y = savedY
            }

            attachDragAndClick(orb, params, container)
            runCatching {
                windowManager.addView(container, params)
                containerView = container
                expandedBar = bar
                stepPill = pill
                collapsedOrb = orb
                centerPillOrb = centerGlowPill
                micIconView = micBtn
                muteIconView = muteBtn
                layoutParams = params
                refreshControlStyles(runner.isMuted.value)
                scheduleAutoDock()
            }
        }
    }

    fun ensureVisible() {
        if (!explicitlyShown) return
        mainHandler.post {
            if (containerView == null) {
                show()
            } else if (containerView?.visibility != View.VISIBLE) {
                containerView?.visibility = View.VISIBLE
            }
        }
    }

    private fun refreshControlStyles(muted: Boolean) {
        muteIconView?.apply {
            visibility = if (voiceActive) View.VISIBLE else View.GONE
            setHighlight(muted, activeRed = true)
        }
        micIconView?.setHighlight(voiceActive, activeRed = false)
        centerPillOrb?.setActive(voiceActive || runner.isRunning.value)
    }

    private fun scheduleAutoDock() {
        mainHandler.removeCallbacks(autoDockRunnable)
    }

    private fun dockToNearestEdge() {
        // Disabled per user request: keep the orb at its exact saved position without sliding to the side.
    }

    private fun undockFromEdge() {
        mainHandler.removeCallbacks(autoDockRunnable)
        val container = containerView ?: return
        val params = layoutParams ?: return
        if (isDocked) {
            params.x = orbPrefs.getInt("orb_x", 0)
            params.y = orbPrefs.getInt("orb_y", (28 * context.resources.displayMetrics.density).toInt())
            isDocked = false
            container.alpha = 1.0f
            runCatching { windowManager.updateViewLayout(container, params) }
        }
    }

    private fun toggleBar(forceShow: Boolean? = null) {
        val bar = expandedBar ?: return
        val showNow = forceShow ?: (bar.visibility != View.VISIBLE)
        if (showNow) undockFromEdge()
        bar.visibility = if (showNow) View.VISIBLE else View.GONE
        collapsedOrb?.visibility = if (showNow) View.GONE else View.VISIBLE
        val container = containerView
        val params = layoutParams
        if (container != null && params != null) {
            val density = context.resources.displayMetrics.density
            val halfScreen = context.resources.displayMetrics.widthPixels / 2
            val margin = if (showNow) (145 * density).toInt() else (40 * density).toInt()
            val maxX = (halfScreen - margin).coerceAtLeast(0)
            params.width = if (showNow) (280 * density).toInt() else WindowManager.LayoutParams.WRAP_CONTENT
            params.x = orbPrefs.getInt("orb_x", 0).coerceIn(-maxX, maxX)
            container.requestLayout()
            bar.requestLayout()
            runCatching { windowManager.updateViewLayout(container, params) }
        }
        if (showNow) refreshControlStyles(runner.isMuted.value) else scheduleAutoDock()
    }

    private fun startVoiceMode(initialDelayMs: Long = 200L) {
        com.novatask.api.voicegate.OfflineWakeWordService.setCommandCaptureActive(true)
        voiceActive = true
        refreshControlStyles(runner.isMuted.value)
        collapsedOrb?.setActive(true)
        centerPillOrb?.setActive(true)
        updateStep("🎙 Listening...")
        listenNextLoop(initialDelayMs)
    }

    private fun stopVoiceMode() {
        voiceActive = false
        bargeInJob?.cancel()
        bargeInJob = null
        runCatching { speechRecognizer?.cancel() }
        com.novatask.api.voicegate.OfflineWakeWordService.setCommandCaptureActive(false)
        refreshControlStyles(runner.isMuted.value)
        collapsedOrb?.setActive(runner.isRunning.value)
        centerPillOrb?.setActive(runner.isRunning.value)
        if (!runner.isRunning.value) updateStep(null)
    }

    private fun listenNextLoop(delayMs: Long = 200L) {
        if (!voiceActive || runner.isMuted.value) return
        if (runner.voice.isSpeakingFlow.value) {
            waitForTtsOrBargeIn()
            return
        }
        mainHandler.postDelayed({
            if (!voiceActive) return@postDelayed
            if (runner.voice.isSpeakingFlow.value) {
                waitForTtsOrBargeIn()
                return@postDelayed
            }
            launchRecognizerOnce { spoken ->
                val clean = spoken?.trim().orEmpty()
                if (clean.length >= 2 && !runner.voice.isSpeakingFlow.value) {
                    handleSpokenPhrase(clean)
                }
                if (voiceActive) {
                    mainHandler.postDelayed({ listenNextLoop(250L) }, 250L)
                }
            }
        }, delayMs)
    }

    private fun waitForTtsOrBargeIn() {
        if (!voiceActive || bargeInJob?.isActive == true) return
        updateStep("🔊 Speaking...")
        bargeInJob = voiceScope.launch {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(sampleRate)
            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull()

            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            if (recorder != null && recorder.state == AudioRecord.STATE_INITIALIZED) {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = runCatching { AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true } }.getOrNull()
                }
                if (NoiseSuppressor.isAvailable()) {
                    ns = runCatching { NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true } }.getOrNull()
                }
                runCatching { recorder.startRecording() }
            }

            val frame = ShortArray(1280) // 80ms
            var loudFrames = 0
            try {
                while (isActive && voiceActive && runner.voice.isSpeakingFlow.value) {
                    if (recorder != null && recorder.state == AudioRecord.STATE_INITIALIZED) {
                        val read = recorder.read(frame, 0, frame.size)
                        if (read > 0 && SherpaOnnxBridge.computeRms(frame, read) >= 2400f) {
                            loudFrames++
                            if (loudFrames >= 3) {
                                // User is speaking over Nova (barge-in): stop TTS and listen immediately
                                mainHandler.post { runner.voice.stopSpeaking() }
                                break
                            }
                        } else {
                            loudFrames = 0
                        }
                    } else {
                        delay(100)
                    }
                }
            } finally {
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
            }

            if (voiceActive) {
                delay(260)
                mainHandler.post {
                    if (voiceActive) listenNextLoop(80L)
                }
            }
        }
    }

    private fun handleSpokenPhrase(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val lower = text.lowercase()

        when {
            lower.contains("stop listening") || lower.contains("mic off") ||
                lower.contains("call cut") || lower.contains("cut call") || lower == "cut" ||
                lower.contains("nova disconnect") || lower.contains("nova band karo") ||
                lower.contains("माइक बंद") || lower.contains("सुनना बंद") || lower.contains("बंद करो") -> {
                stopVoiceMode()
                runner.speakDirect("Disconnected.", queue = false)
                hide()
            }
            SpeakerMath.isMutePhrase(text) -> {
                runner.setMuted(true)
                refreshControlStyles(true)
                updateStep("Muted")
            }
            SpeakerMath.isUnmutePhrase(text) -> {
                runner.setMuted(false)
                refreshControlStyles(false)
                runner.speakDirect("Unmuted, I am listening.", queue = false)
                updateStep("Listening")
            }
            lower.contains("end task") || lower.contains("stop task") ||
                lower.contains("टास्क बंद") || lower.contains("एंड टास्क") || lower == "stop" -> {
                runner.stopTask(announce = true)
                runner.speakDirect("Task stopped.", queue = false)
            }
            else -> {
                runner.startTask(text)
            }
        }
    }

    private fun launchRecognizerOnce(onDone: (String?) -> Unit) {
        mainHandler.post {
            try {
                if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                    onDone(null)
                    return@post
                }
                runCatching { speechRecognizer?.destroy() }
                val sr = SpeechRecognizer.createSpeechRecognizer(context)
                speechRecognizer = sr
                var delivered = false
                fun finish(res: String?) {
                    if (!delivered) {
                        delivered = true
                        onDone(res)
                    }
                }
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (voiceActive) updateStep("🎙 Listening...")
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) { finish(null) }
                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (!text.isNullOrBlank()) updateStep("▶ ${text.trim().take(36)}")
                        finish(text)
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                        if (!partial.isNullOrBlank() && voiceActive) {
                            updateStep("🎙 ${partial.take(36)}")
                        }
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 500L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 850L)
                }
                runCatching { sr.startListening(intent) }.onFailure { finish(null) }
            } catch (_: Throwable) {
                onDone(null)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndClick(
        target: View,
        params: WindowManager.LayoutParams,
        root: View
    ) {
        var initY = 0
        var initX = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        target.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    undockFromEdge()
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (touchY - event.rawY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    val density = context.resources.displayMetrics.density
                    val halfScreen = context.resources.displayMetrics.widthPixels / 2
                    val maxX = (halfScreen - (42 * density)).toInt().coerceAtLeast(0)
                    params.x = (initX + dx).coerceIn(-maxX, maxX)
                    params.y = (initY + dy).coerceAtLeast(0)
                    runCatching { windowManager.updateViewLayout(root, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        orbPrefs.edit()
                            .putInt("orb_x", params.x)
                            .putInt("orb_y", params.y)
                            .apply()
                    } else {
                        v.playSoundEffect(SoundEffectConstants.CLICK)
                        if (runner.voice.isSpeakingFlow.value) {
                            runner.voice.stopSpeaking()
                            if (!voiceActive) startVoiceMode(120L)
                        } else {
                            toggleBar()
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun activateFromWakeWord() {
        explicitlyShown = true
        mainHandler.post {
            try {
                if (containerView == null) show()
                mainHandler.postDelayed({
                    try {
                        toggleBar(false)
                        if (!voiceActive) {
                            startVoiceMode(initialDelayMs = 850L)
                        } else {
                            updateStep("🎙 Listening...")
                        }
                    } catch (_: Throwable) {
                    }
                }, 60L)
            } catch (_: Throwable) {
            }
        }
    }

    fun updateStep(label: String?) {
        mainHandler.post {
            val pill = stepPill ?: return@post
            if (label.isNullOrBlank()) {
                pill.visibility = View.GONE
                collapsedOrb?.setActive(voiceActive)
                centerPillOrb?.setActive(voiceActive)
            } else {
                pill.text = label
                pill.visibility = View.VISIBLE
                collapsedOrb?.setActive(true)
                centerPillOrb?.setActive(true)
            }
        }
    }

    fun setVisibleForCapture(visible: Boolean) {
        val apply = Runnable { containerView?.alpha = if (visible) 1f else 0f }
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run() else mainHandler.post(apply)
    }

    fun hide() {
        explicitlyShown = false
        mainHandler.post {
            stopVoiceMode()
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            collapsedOrb?.stopAnim()
            centerPillOrb?.stopAnim()
            containerView?.let { runCatching { windowManager.removeView(it) } }
            containerView = null
            expandedBar = null
            stepPill = null
            collapsedOrb = null
            centerPillOrb = null
        }
    }

    private enum class IconType { PLUS, UPLOAD, MIC, MUTE, CLOSE }

    private class VectorCircleButton(context: Context, private val type: IconType) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val rect = RectF()
        private var highlighted = false
        private var isRed = false

        fun setHighlight(on: Boolean, activeRed: Boolean) {
            highlighted = on
            isRed = activeRed
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) / 2f

            val centerCol = when {
                highlighted && isRed -> Color.argb(240, 153, 27, 27)
                highlighted -> Color.argb(240, 30, 64, 175)
                else -> Color.argb(235, 32, 34, 52)
            }
            val edgeCol = Color.argb(245, 10, 12, 22)
            bgPaint.shader = RadialGradient(cx, cy, r, centerCol, edgeCol, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r - 1f, bgPaint)

            val s = r * 0.42f
            strokePaint.strokeWidth = r * 0.11f

            when (type) {
                IconType.MIC -> {
                    // Clean Material-style microphone capsule + arc + stem + base
                    rect.set(cx - s * 0.28f, cy - s * 0.78f, cx + s * 0.28f, cy + s * 0.12f)
                    canvas.drawRoundRect(rect, s * 0.28f, s * 0.28f, strokePaint)
                    rect.set(cx - s * 0.58f, cy - s * 0.28f, cx + s * 0.58f, cy + s * 0.44f)
                    canvas.drawArc(rect, 0f, 180f, false, strokePaint)
                    canvas.drawLine(cx, cy + s * 0.44f, cx, cy + s * 0.78f, strokePaint)
                    canvas.drawLine(cx - s * 0.34f, cy + s * 0.78f, cx + s * 0.34f, cy + s * 0.78f, strokePaint)
                }
                IconType.MUTE -> {
                    // Clean speaker icon with mute slash
                    val p = Path().apply {
                        moveTo(cx - s * 0.62f, cy - s * 0.26f)
                        lineTo(cx - s * 0.26f, cy - s * 0.26f)
                        lineTo(cx + s * 0.22f, cy - s * 0.64f)
                        lineTo(cx + s * 0.22f, cy + s * 0.64f)
                        lineTo(cx - s * 0.26f, cy + s * 0.26f)
                        lineTo(cx - s * 0.62f, cy + s * 0.26f)
                        close()
                    }
                    canvas.drawPath(p, strokePaint)
                    canvas.drawLine(cx + s * 0.44f, cy - s * 0.32f, cx + s * 0.78f, cy + s * 0.32f, strokePaint)
                    canvas.drawLine(cx + s * 0.78f, cy - s * 0.32f, cx + s * 0.44f, cy + s * 0.32f, strokePaint)
                }
                IconType.CLOSE -> {
                    val d = s * 0.68f
                    canvas.drawLine(cx - d, cy - d, cx + d, cy + d, strokePaint)
                    canvas.drawLine(cx + d, cy - d, cx - d, cy + d, strokePaint)
                }
                else -> Unit
            }
        }
    }

    private class AuroraFogOrbView(context: Context, private val isPill: Boolean = false) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pillRect = RectF()
        private var phase = 0f
        private var active = false
        private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 2800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }

        fun setActive(isActive: Boolean) {
            active = isActive
            invalidate()
        }

        fun stopAnim() {
            animator.cancel()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val rad = Math.toRadians(phase.toDouble())
            val boost = if (active) 1.25f else 1.0f

            if (isPill) {
                // Soft unboxed Gemini Live aurora glow (no hard box or border)
                val shiftX1 = (sin(rad) * width * 0.20f).toFloat()
                val shiftY1 = (cos(rad) * height * 0.12f).toFloat()
                val rx = width * 0.48f
                paint.shader = RadialGradient(
                    cx + shiftX1, cy + shiftY1, rx,
                    intArrayOf(
                        Color.argb((220 * boost).toInt().coerceAtMost(255), 147, 197, 253),
                        Color.argb(175, 59, 130, 246),
                        Color.argb(95, 99, 102, 241),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0.0f, 0.36f, 0.68f, 1.0f),
                    Shader.TileMode.CLAMP
                )
                pillRect.set(0f, 0f, width.toFloat(), height.toFloat())
                canvas.drawRoundRect(pillRect, height / 2f, height / 2f, paint)

                val shiftX2 = (cos(rad * 2.0) * width * 0.18f).toFloat()
                val shiftY2 = (sin(rad * 2.0) * height * 0.10f).toFloat()
                paint.shader = RadialGradient(
                    cx - shiftX2, cy - shiftY2, rx * 0.78f,
                    intArrayOf(
                        Color.argb((200 * boost).toInt().coerceAtMost(255), 56, 189, 248),
                        Color.argb(115, 168, 85, 247),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0.0f, 0.52f, 1.0f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(pillRect, height / 2f, height / 2f, paint)
                return
            }

            val maxR = (minOf(width, height) / 2f) * 0.74f
            val driftX = (sin(rad) * maxR * 0.14).toFloat()
            val driftY = (cos(rad) * maxR * 0.12).toFloat()

            paint.shader = RadialGradient(
                cx + driftX * 0.5f, cy - driftY * 0.5f, maxR,
                intArrayOf(
                    Color.argb((155 * boost).toInt().coerceAtMost(245), 56, 189, 248),
                    Color.argb((80 * boost).toInt().coerceAtMost(200), 99, 102, 241),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.55f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, maxR, paint)

            paint.shader = RadialGradient(
                cx - driftX, cy + driftY, maxR * 0.78f,
                intArrayOf(
                    Color.argb((180 * boost).toInt().coerceAtMost(245), 168, 85, 247),
                    Color.argb(65, 217, 70, 239),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.50f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx - driftX, cy + driftY, maxR * 0.78f, paint)

            paint.shader = RadialGradient(
                cx + driftX * 0.7f, cy + driftY * 0.4f, maxR * 0.58f,
                intArrayOf(
                    Color.argb((215 * boost).toInt().coerceAtMost(255), 224, 242, 254),
                    Color.argb(85, 56, 189, 248),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.48f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx + driftX * 0.7f, cy + driftY * 0.4f, maxR * 0.58f, paint)
        }
    }
}
