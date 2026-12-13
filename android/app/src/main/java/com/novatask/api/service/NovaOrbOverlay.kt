package com.novatask.api.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import com.novatask.api.MainActivity
import kotlin.math.abs
import kotlin.math.sin

/**
 * Gemini-style rotating aurora/foggy floating orb with soft shadow, live step pill,
 * and tap-to-open quick command bar that stays non-blocking and hides via alpha=0 for screenshots.
 */
class NovaOrbOverlay(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var containerView: LinearLayout? = null
    private var quickBar: LinearLayout? = null
    private var stepPill: TextView? = null
    private var orbView: GeminiAuroraOrbView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var quickInput: EditText? = null

    fun show() {
        if (!Settings.canDrawOverlays(context)) return
        mainHandler.post {
            if (containerView != null) {
                containerView?.alpha = 1f
                return@post
            }
            val density = context.resources.displayMetrics.density
            val orbSize = (64 * density).toInt()

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val pillBg = GradientDrawable().apply {
                setColor(Color.argb(225, 11, 16, 38))
                cornerRadius = 18 * density
                setStroke((1 * density).toInt(), Color.argb(140, 56, 189, 248))
            }

            val pill = TextView(context).apply {
                textSize = 12f
                setTextColor(Color.WHITE)
                setPadding((14 * density).toInt(), (7 * density).toInt(), (14 * density).toInt(), (7 * density).toInt())
                background = pillBg
                visibility = View.GONE
                maxWidth = (220 * density).toInt()
                setSingleLine(true)
            }

            val barBg = GradientDrawable().apply {
                setColor(Color.argb(240, 15, 23, 42))
                cornerRadius = 20 * density
                setStroke((1.5f * density).toInt(), Color.argb(170, 99, 102, 241))
            }
            val bar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = barBg
                setPadding((10 * density).toInt(), (6 * density).toInt(), (8 * density).toInt(), (6 * density).toInt())
                visibility = View.GONE
            }

            val input = EditText(context).apply {
                hint = "Ask NovaTask..."
                setHintTextColor(Color.argb(160, 148, 163, 184))
                setTextColor(Color.WHITE)
                textSize = 13f
                background = null
                width = (170 * density).toInt()
                setSingleLine(true)
            }
            val runBtn = Button(context).apply {
                text = "Go"
                textSize = 12f
                setTextColor(Color.rgb(9, 13, 31))
                setBackgroundColor(Color.rgb(56, 189, 248))
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                setOnClickListener {
                    it.playSoundEffect(SoundEffectConstants.CLICK)
                    val goal = input.text?.toString()?.trim().orEmpty()
                    if (goal.isNotEmpty()) {
                        input.setText("")
                        toggleQuickBar(false)
                        val open = Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            putExtra("extra_goal", goal)
                        }
                        context.startActivity(open)
                    }
                }
            }
            bar.addView(input)
            bar.addView(runBtn)

            val orb = GeminiAuroraOrbView(context).apply {
                layoutParams = LinearLayout.LayoutParams(orbSize, orbSize)
            }

            container.addView(bar)
            container.addView(pill)
            container.addView(orb)

            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = (12 * density).toInt()
                y = (280 * density).toInt()
            }

            attachDragAndClick(orb, params, container)
            runCatching {
                windowManager.addView(container, params)
                containerView = container
                quickBar = bar
                quickInput = input
                stepPill = pill
                orbView = orb
                layoutParams = params
            }
        }
    }

    private fun toggleQuickBar(forceShow: Boolean? = null) {
        val bar = quickBar ?: return
        val params = layoutParams ?: return
        val container = containerView ?: return
        val showNow = forceShow ?: (bar.visibility != View.VISIBLE)
        bar.visibility = if (showNow) View.VISIBLE else View.GONE
        params.flags = if (showNow) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        }
        runCatching { windowManager.updateViewLayout(container, params) }
        if (showNow) quickInput?.requestFocus()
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
                        toggleQuickBar()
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
                orbView?.setActive(false)
            } else {
                pill.text = label
                pill.visibility = View.VISIBLE
                orbView?.setActive(true)
            }
        }
    }

    fun setVisibleForCapture(visible: Boolean) {
        val apply = Runnable { containerView?.alpha = if (visible) 1f else 0f }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply.run()
        } else {
            mainHandler.post(apply)
        }
    }

    fun hide() {
        mainHandler.post {
            orbView?.stopAnim()
            containerView?.let { runCatching { windowManager.removeView(it) } }
            containerView = null
            quickBar = null
            quickInput = null
            stepPill = null
            orbView = null
        }
    }

    private class GeminiAuroraOrbView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val matrix = Matrix()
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
            val driftY = (kotlin.math.cos(rad) * maxR * 0.14).toFloat()
            val aBoost = if (active) 1.25f else 1.0f

            // Layer 1: Wide outer shadow & cyan mist (pure fog, zero hard edges)
            paint.shader = RadialGradient(
                cx + driftX * 0.5f, cy - driftY * 0.5f, maxR,
                intArrayOf(
                    Color.argb((150 * aBoost).toInt().coerceAtMost(245), 56, 189, 248),
                    Color.argb((75 * aBoost).toInt().coerceAtMost(200), 99, 102, 241),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.55f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, maxR, paint)

            // Layer 2: Drifting violet-magenta fog cloud
            paint.shader = RadialGradient(
                cx - driftX, cy + driftY, maxR * 0.78f,
                intArrayOf(
                    Color.argb((175 * aBoost).toInt().coerceAtMost(245), 168, 85, 247),
                    Color.argb(65, 217, 70, 239),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.50f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx - driftX, cy + driftY, maxR * 0.78f, paint)

            // Layer 3: Soft diffused luminous mist core (no solid border)
            paint.shader = RadialGradient(
                cx + driftX * 0.7f, cy + driftY * 0.4f, maxR * 0.58f,
                intArrayOf(
                    Color.argb(215, 224, 242, 254),
                    Color.argb(120, 56, 189, 248),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.48f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx + driftX * 0.7f, cy + driftY * 0.4f, maxR * 0.58f, paint)
            paint.shader = null
        }
    }
}
