package com.novatask.api.service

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
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.novatask.api.MainActivity
import kotlin.math.abs

/**
 * Gemini-style foggy/shadow floating orb that stays visible & clickable across apps,
 * shows the live ReAct step label, and hides via alpha=0 during screenshot capture.
 */
class NovaOrbOverlay(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var containerView: LinearLayout? = null
    private var stepPill: TextView? = null
    private var orbView: FoggyOrbView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    fun show() {
        if (!Settings.canDrawOverlays(context)) return
        mainHandler.post {
            if (containerView != null) {
                containerView?.alpha = 1f
                return@post
            }
            val density = context.resources.displayMetrics.density
            val orbSize = (58 * density).toInt()

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val pill = TextView(context).apply {
                textSize = 11.5f
                setTextColor(Color.WHITE)
                setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
                setBackgroundColor(Color.argb(200, 15, 23, 42))
                visibility = View.GONE
                maxWidth = (210 * density).toInt()
                setSingleLine(true)
            }

            val orb = FoggyOrbView(context).apply {
                layoutParams = LinearLayout.LayoutParams(orbSize, orbSize)
            }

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
                stepPill = pill
                orbView = orb
                layoutParams = params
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
                        val open = Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        context.startActivity(open)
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
            stepPill = null
            orbView = null
        }
    }

    private class FoggyOrbView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var pulse = 0f
        private var active = false
        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1900L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                pulse = it.animatedValue as Float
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
            val maxR = (minOf(width, height) / 2f) * 0.94f

            // Outer foggy shadow aura
            paint.shader = RadialGradient(
                cx, cy, maxR,
                intArrayOf(
                    Color.argb(if (active) 210 else 150, 56, 189, 248),
                    Color.argb(if (active) 120 else 80, 99, 102, 241),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.25f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, maxR * (0.90f + 0.08f * pulse), paint)

            // Inner sliding foggy core
            val shiftX = (pulse - 0.5f) * maxR * 0.25f
            paint.shader = RadialGradient(
                cx + shiftX, cy - shiftX * 0.6f, maxR * 0.58f,
                intArrayOf(
                    Color.argb(245, 224, 242, 254),
                    Color.argb(230, 56, 189, 248),
                    Color.argb(200, 79, 70, 229)
                ),
                floatArrayOf(0.0f, 0.55f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, maxR * 0.54f, paint)
            paint.shader = null
        }
    }
}
