package com.novatask.api.service

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class NovaOrbOverlay(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val runner by lazy { NovaAgentRunner.get(context) }

    private var containerView: LinearLayout? = null
    private var expandedBar: LinearLayout? = null
    private var stepPill: TextView? = null
    private var orbView: AuroraFogOrbView? = null
    private var centerPillOrb: AuroraFogOrbView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var muteBtn: TextView? = null
    private var micBtnView: TextView? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var voiceActive = false

    fun show() {
        val isA11y = context is AccessibilityService
        if (!isA11y && !Settings.canDrawOverlays(context)) return
        mainHandler.post {
            if (containerView != null) {
                containerView?.alpha = 1f
                containerView?.visibility = View.VISIBLE
                return@post
            }
            val density = context.resources.displayMetrics.density
            val orbSize = (56 * density).toInt()
            val circleBtnSize = (42 * density).toInt()

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val pillBg = GradientDrawable().apply {
                setColor(Color.argb(235, 14, 14, 20))
                cornerRadius = 16 * density
                setStroke((1 * density).toInt(), Color.argb(130, 59, 130, 246))
            }

            val pill = TextView(context).apply {
                textSize = 12f
                setTextColor(Color.WHITE)
                setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
                background = pillBg
                visibility = View.GONE
                maxWidth = (180 * density).toInt()
                setSingleLine(true)
            }

            // Gemini-style floating circular icon bar (no text input box)
            val bar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                visibility = View.GONE
            }

            fun makeFrostedCircle(symbol: String, marginLeftDp: Int = 8): TextView {
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(235, 18, 20, 32))
                    setStroke((1 * density).toInt(), Color.argb(95, 255, 255, 255))
                }
                return TextView(context).apply {
                    text = symbol
                    textSize = 16f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = bg
                    layoutParams = LinearLayout.LayoutParams(circleBtnSize, circleBtnSize).apply {
                        leftMargin = (marginLeftDp * density).toInt()
                    }
                }
            }

            val centerGlowPill = AuroraFogOrbView(context, isPill = true).apply {
                layoutParams = LinearLayout.LayoutParams((88 * density).toInt(), (48 * density).toInt())
                setOnClickListener {
                    it.playSoundEffect(SoundEffectConstants.CLICK)
                    if (voiceActive) stopVoiceMode() else startVoiceMode()
                }
            }

            val micView = makeFrostedCircle("🎙", marginLeftDp = 8).apply {
                setOnClickListener {
                    it.playSoundEffect(SoundEffectConstants.CLICK)
                    if (voiceActive) stopVoiceMode() else startVoiceMode()
                }
            }

            val muteView = makeFrostedCircle("🔇", marginLeftDp = 8).apply {
                visibility = View.GONE
                setOnClickListener {
                    it.playSoundEffect(SoundEffectConstants.CLICK)
                    val muted = runner.toggleMute()
                    refreshControlStyles(muted)
                }
            }

            val closeView = makeFrostedCircle("✕", marginLeftDp = 8).apply {
                setOnClickListener {
                    it.playSoundEffect(SoundEffectConstants.CLICK)
                    stopVoiceMode()
                    if (runner.isRunning.value) {
                        runner.stopTask(announce = true)
                    }
                    toggleBar(false)
                }
            }

            bar.addView(centerGlowPill)
            bar.addView(micView)
            bar.addView(muteView)
            bar.addView(closeView)

            val orb = AuroraFogOrbView(context, isPill = false).apply {
                layoutParams = LinearLayout.LayoutParams(orbSize, orbSize).apply {
                    leftMargin = (6 * density).toInt()
                }
            }

            container.addView(bar)
            container.addView(pill)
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

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = (12 * density).toInt()
                y = (260 * density).toInt()
            }

            attachDragAndClick(orb, params, container)
            runCatching {
                windowManager.addView(container, params)
                containerView = container
                expandedBar = bar
                stepPill = pill
                orbView = orb
                centerPillOrb = centerGlowPill
                muteBtn = muteView
                micBtnView = micView
                layoutParams = params
                refreshControlStyles(runner.isMuted.value)
            }
        }
    }

    fun ensureVisible() {
        mainHandler.post {
            if (containerView == null) {
                show()
            } else if (containerView?.visibility != View.VISIBLE) {
                containerView?.visibility = View.VISIBLE
            }
        }
    }

    private fun refreshControlStyles(muted: Boolean) {
        muteBtn?.apply {
            visibility = if (voiceActive) View.VISIBLE else View.GONE
            text = if (muted) "🔇" else "🔊"
            (background as? GradientDrawable)?.setColor(
                if (muted) Color.argb(235, 185, 28, 28) else Color.argb(235, 18, 20, 32)
            )
        }
        micBtnView?.apply {
            text = "🎙"
            (background as? GradientDrawable)?.setColor(
                if (voiceActive) Color.argb(235, 37, 99, 235) else Color.argb(235, 18, 20, 32)
            )
        }
        centerPillOrb?.setActive(voiceActive || runner.isRunning.value)
    }

    private fun toggleBar(forceShow: Boolean? = null) {
        val bar = expandedBar ?: return
        val showNow = forceShow ?: (bar.visibility != View.VISIBLE)
        bar.visibility = if (showNow) View.VISIBLE else View.GONE
        orbView?.visibility = if (showNow) View.GONE else View.VISIBLE
        if (showNow) refreshControlStyles(runner.isMuted.value)
    }

    private fun startVoiceMode() {
        voiceActive = true
        refreshControlStyles(runner.isMuted.value)
        orbView?.setActive(true)
        listenNextLoop()
    }

    private fun stopVoiceMode() {
        voiceActive = false
        runCatching { speechRecognizer?.cancel() }
        refreshControlStyles(runner.isMuted.value)
        orbView?.setActive(runner.isRunning.value)
    }

    private fun listenNextLoop() {
        if (!voiceActive) return
        mainHandler.postDelayed({
            if (!voiceActive) return@postDelayed
            launchRecognizerOnce { spoken ->
                if (!spoken.isNullOrBlank()) {
                    handleSpokenPhrase(spoken)
                }
                if (voiceActive) {
                    mainHandler.postDelayed({ listenNextLoop() }, 550)
                }
            }
        }, 200)
    }

    private fun handleSpokenPhrase(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val lower = text.lowercase()

        when {
            lower.contains("stop listening") || lower.contains("mic off") ||
                lower.contains("माइक बंद") || lower.contains("सुनना बंद") -> {
                stopVoiceMode()
                runner.speakDirect("Listening stopped.", queue = false)
                updateStep("Mic Off")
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
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) { finish(null) }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    finish(text)
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            runCatching { sr.startListening(intent) }.onFailure { finish(null) }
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
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (touchX - event.rawX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    params.x = (initX + dx).coerceAtLeast(0)
                    params.y = (initY + dy).coerceAtLeast(0)
                    runCatching { windowManager.updateViewLayout(root, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        v.playSoundEffect(SoundEffectConstants.CLICK)
                        toggleBar()
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun updateStep(label: String?) {
        mainHandler.post {
            val pill = stepPill ?: return@post
            if (label.isNullOrBlank()) {
                pill.visibility = View.GONE
                orbView?.setActive(voiceActive)
                centerPillOrb?.setActive(voiceActive)
            } else {
                pill.text = label
                pill.visibility = View.VISIBLE
                orbView?.setActive(true)
                centerPillOrb?.setActive(true)
            }
        }
    }

    fun setVisibleForCapture(visible: Boolean) {
        val apply = Runnable { containerView?.alpha = if (visible) 1f else 0f }
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run() else mainHandler.post(apply)
    }

    fun hide() {
        mainHandler.post {
            stopVoiceMode()
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            orbView?.stopAnim()
            centerPillOrb?.stopAnim()
            containerView?.let { runCatching { windowManager.removeView(it) } }
            containerView = null
            expandedBar = null
            stepPill = null
            orbView = null
            centerPillOrb = null
        }
    }

    private class AuroraFogOrbView(context: Context, private val isPill: Boolean = false) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pillRect = RectF()
        private var phase = 0f
        private var active = false
        private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 3200L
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
                val r = height / 2f
                pillRect.set(0f, 0f, width.toFloat(), height.toFloat())
                paint.shader = null
                paint.color = Color.argb(240, 14, 18, 32)
                canvas.drawRoundRect(pillRect, r, r, paint)

                val shiftX = (sin(rad) * width * 0.14f).toFloat()
                paint.shader = RadialGradient(
                    cx + shiftX, height * 0.85f, width * 0.65f,
                    intArrayOf(
                        Color.argb((195 * boost).toInt().coerceAtMost(255), 147, 197, 253),
                        Color.argb(130, 59, 130, 246),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0.0f, 0.55f, 1.0f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(pillRect, r, r, paint)
                paint.shader = null
                return
            }

            val maxR = (minOf(width, height) / 2f) * 0.96f
            val driftX = (sin(rad) * maxR * 0.16).toFloat()
            val driftY = (cos(rad) * maxR * 0.14).toFloat()

            paint.shader = RadialGradient(
                cx + driftX * 0.5f, cy - driftY * 0.5f, maxR,
                intArrayOf(
                    Color.argb((150 * boost).toInt().coerceAtMost(245), 56, 189, 248),
                    Color.argb((75 * boost).toInt().coerceAtMost(200), 99, 102, 241),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.55f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, maxR, paint)

            paint.shader = RadialGradient(
                cx - driftX, cy + driftY, maxR * 0.78f,
                intArrayOf(
                    Color.argb((175 * boost).toInt().coerceAtMost(245), 168, 85, 247),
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
                    Color.argb((210 * boost).toInt().coerceAtMost(255), 224, 242, 254),
                    Color.argb(80, 56, 189, 248),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.48f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx + driftX * 0.7f, cy + driftY * 0.4f, maxR * 0.58f, paint)
        }
    }
}
