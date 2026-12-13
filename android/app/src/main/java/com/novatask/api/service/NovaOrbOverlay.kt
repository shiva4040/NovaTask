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
import android.widget.Button
import android.widget.EditText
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
    private var sidePanel: LinearLayout? = null
    private var stepPill: TextView? = null
    private var orbView: AuroraFogOrbView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var quickInput: EditText? = null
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
            val orbSize = (60 * density).toInt()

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
                maxWidth = (200 * density).toInt()
                setSingleLine(true)
            }

            val panelBg = GradientDrawable().apply {
                setColor(Color.argb(245, 16, 16, 22))
                cornerRadius = 18 * density
                setStroke((1.2f * density).toInt(), Color.argb(190, 59, 130, 246))
            }

            val panel = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = panelBg
                setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
                visibility = View.GONE
            }

            val inputBg = GradientDrawable().apply {
                setColor(Color.argb(255, 26, 26, 35))
                cornerRadius = 12 * density
                setStroke((1 * density).toInt(), Color.argb(120, 148, 163, 184))
            }

            val input = EditText(context).apply {
                hint = "Ask NovaTask..."
                setHintTextColor(Color.argb(160, 161, 161, 170))
                setTextColor(Color.WHITE)
                textSize = 13f
                background = inputBg
                setPadding((10 * density).toInt(), (7 * density).toInt(), (10 * density).toInt(), (7 * density).toInt())
                width = (146 * density).toInt()
                setSingleLine(true)
            }

            val goBg = GradientDrawable().apply {
                setColor(Color.rgb(59, 130, 246))
                cornerRadius = 12 * density
            }
            val goBtn = Button(context).apply {
                text = "Go"
                isAllCaps = false
                textSize = 12.5f
                setTextColor(Color.WHITE)
                background = goBg
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                setPadding((13 * density).toInt(), (7 * density).toInt(), (13 * density).toInt(), (7 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = (8 * density).toInt() }
                setOnClickListener {
                    it.playSoundEffect(SoundEffectConstants.CLICK)
                    val goal = input.text?.toString()?.trim().orEmpty()
                    if (goal.isNotEmpty()) {
                        input.setText("")
                        toggleSidePanel(false)
                        runner.startTask(goal)
                    }
                }
            }

            fun makeCircleIcon(symbol: String, bgColor: Int): TextView {
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(bgColor)
                    setStroke((1 * density).toInt(), Color.argb(110, 255, 255, 255))
                }
                val sz = (36 * density).toInt()
                return TextView(context).apply {
                    text = symbol
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = bg
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                        leftMargin = (8 * density).toInt()
                    }
                }
            }

            val micView = makeCircleIcon("🎙", Color.rgb(24, 24, 34)).apply {
                setOnClickListener {
                    it.playSoundEffect(SoundEffectConstants.CLICK)
                    if (voiceActive) {
                        stopVoiceMode()
                    } else {
                        startVoiceMode()
                    }
                }
            }

            val muteView = makeCircleIcon("🔇", Color.rgb(24, 24, 34)).apply {
                visibility = View.GONE
                setOnClickListener {
                    it.playSoundEffect(SoundEffectConstants.CLICK)
                    val muted = runner.toggleMute()
                    refreshControlStyles(muted)
                }
            }

            panel.addView(input)
            panel.addView(goBtn)
            panel.addView(micView)
            panel.addView(muteView)

            val orb = AuroraFogOrbView(context).apply {
                layoutParams = LinearLayout.LayoutParams(orbSize, orbSize).apply {
                    leftMargin = (6 * density).toInt()
                }
            }

            container.addView(panel)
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
                sidePanel = panel
                quickInput = input
                stepPill = pill
                orbView = orb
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
                if (muted) Color.rgb(185, 28, 28) else Color.rgb(24, 24, 34)
            )
        }
        micBtnView?.apply {
            text = "🎙"
            (background as? GradientDrawable)?.setColor(
                if (voiceActive) Color.rgb(22, 163, 74) else Color.rgb(24, 24, 34)
            )
        }
    }

    private fun toggleSidePanel(forceShow: Boolean? = null) {
        val panel = sidePanel ?: return
        val params = layoutParams ?: return
        val container = containerView ?: return
        val showNow = forceShow ?: (panel.visibility != View.VISIBLE)
        panel.visibility = if (showNow) View.VISIBLE else View.GONE
        params.flags = if (showNow) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        runCatching { windowManager.updateViewLayout(container, params) }
        if (showNow) {
            refreshControlStyles(runner.isMuted.value)
            quickInput?.requestFocus()
        }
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
                        toggleSidePanel()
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
            } else {
                pill.text = label
                pill.visibility = View.VISIBLE
                orbView?.setActive(true)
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
            containerView?.let { runCatching { windowManager.removeView(it) } }
            containerView = null
            sidePanel = null
            quickInput = null
            stepPill = null
            orbView = null
        }
    }

    private class AuroraFogOrbView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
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
            val maxR = (minOf(width, height) / 2f) * 0.96f
            val rad = Math.toRadians(phase.toDouble())
            val driftX = (sin(rad) * maxR * 0.16).toFloat()
            val driftY = (cos(rad) * maxR * 0.14).toFloat()
            val boost = if (active) 1.25f else 1.0f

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
