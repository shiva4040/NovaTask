package com.novatask.api.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.novatask.api.data.ReActTurn
import com.novatask.api.data.ScreenNode
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

class NovaAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen observation is pulled on-demand by the ReAct agent loop.
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun currentPackageName(): String = rootInActiveWindow?.packageName?.toString().orEmpty()

    fun captureScreenNodes(maxNodes: Int = 60): List<ScreenNode> {
        val root = rootInActiveWindow ?: return emptyList()
        val result = mutableListOf<ScreenNode>()
        collectNodes(root, result, maxNodes)
        return result
    }

    private fun collectNodes(node: AccessibilityNodeInfo?, out: MutableList<ScreenNode>, maxNodes: Int) {
        if (node == null || out.size >= maxNodes) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val id = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
        val isInteresting = text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || node.isEditable
        if (isInteresting) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                out.add(
                    ScreenNode(
                        text = text.take(80),
                        desc = desc.take(80),
                        id = id.take(40),
                        clickable = node.isClickable,
                        editable = node.isEditable,
                        cx = rect.centerX(),
                        cy = rect.centerY()
                    )
                )
            }
        }
        for (i in 0 until node.childCount) {
            if (out.size >= maxNodes) break
            collectNodes(node.getChild(i), out, maxNodes)
        }
    }

    suspend fun captureScreenshotBase64(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val bmp = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        val software = bmp?.copy(Bitmap.Config.ARGB_8888, false)
                        result.hardwareBuffer.close()
                        val b64 = software?.let {
                            val baos = ByteArrayOutputStream()
                            val scaled = Bitmap.createScaledBitmap(it, 540, (540f * it.height / it.width).toInt().coerceAtLeast(1), true)
                            scaled.compress(Bitmap.CompressFormat.JPEG, 65, baos)
                            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                        }
                        if (cont.isActive) cont.resume(b64)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        }
    }

    fun executeAction(turn: ReActTurn): String {
        return when (turn.action.lowercase()) {
            "tap" -> {
                if (turn.x > 0 && turn.y > 0) {
                    dispatchTap(turn.x.toFloat(), turn.y.toFloat())
                    "Tapped (${turn.x}, ${turn.y}) [${turn.target}]"
                } else {
                    "Skipped tap: no valid coordinates for '${turn.target}'"
                }
            }
            "swipe" -> {
                dispatchSwipe(turn.direction)
                "Swiped ${turn.direction}"
            }
            "input_text" -> {
                val root = rootInActiveWindow
                val focused = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (focused != null) {
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, turn.text)
                    }
                    focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    "Typed '${turn.text}'"
                } else {
                    "No focused editable field found"
                }
            }
            "back" -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
                "Pressed Back"
            }
            "home" -> {
                performGlobalAction(GLOBAL_ACTION_HOME)
                "Pressed Home"
            }
            "open_app" -> launchAppByHint(turn.target)
            "notify" -> "Notify: ${turn.text.ifBlank { turn.target }}"
            "wait" -> "Waited for next observation"
            "done" -> turn.summary.ifBlank { "Goal completed" }
            else -> "No-op action '${turn.action}'"
        }
    }

    private fun dispatchTap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 80)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun dispatchSwipe(direction: String) {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val cy = dm.heightPixels / 2f
        val path = Path().apply {
            when (direction.lowercase()) {
                "down" -> { moveTo(cx, cy - 300f); lineTo(cx, cy + 300f) }
                "left" -> { moveTo(cx + 300f, cy); lineTo(cx - 300f, cy) }
                "right" -> { moveTo(cx - 300f, cy); lineTo(cx + 300f, cy) }
                else -> { moveTo(cx, cy + 300f); lineTo(cx, cy - 300f) }
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 260)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun launchAppByHint(target: String): String {
        val pm = packageManager
        val direct = pm.getLaunchIntentForPackage(target)
        if (direct != null) {
            direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(direct)
            return "Opened package $target"
        }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = pm.queryIntentActivities(intent, 0).firstOrNull {
            it.loadLabel(pm).toString().contains(target, ignoreCase = true)
        }
        return if (match != null) {
            val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (launch != null) startActivity(launch)
            "Opened ${match.loadLabel(pm)}"
        } else {
            "App not found for '$target'"
        }
    }

    companion object {
        @Volatile
        var instance: NovaAccessibilityService? = null
    }
}
