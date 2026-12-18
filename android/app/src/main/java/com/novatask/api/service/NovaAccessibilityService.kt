package com.novatask.api.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.novatask.api.data.ReActTurn
import com.novatask.api.data.ScreenNode
import com.novatask.api.data.UiSnapshot
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

class NovaAccessibilityService : AccessibilityService() {

    private var lastSnapshotNodes: List<AccessibilityNodeInfo> = emptyList()
    private var orbOverlay: NovaOrbOverlay? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        com.novatask.api.data.CrashLogStore.install(applicationContext)
        instance = this
        NovaAgentRunner.get(applicationContext)
        orbOverlay = NovaOrbOverlay(this)
    }

    fun showOrb() {
        orbOverlay?.show()
    }

    fun hideOrb() {
        orbOverlay?.hide()
    }

    fun activateOrbVoice() {
        orbOverlay?.show()
        orbOverlay?.activateFromWakeWord()
    }

    fun updateOrbStep(label: String?) {
        orbOverlay?.updateStep(label)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        orbOverlay?.ensureVisible()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        orbOverlay?.hide()
        orbOverlay = null
        instance = null
        lastSnapshotNodes = emptyList()
        super.onDestroy()
    }

    fun captureUiSnapshot(maxNodes: Int = 80): UiSnapshot {
        val nodeInfos = mutableListOf<AccessibilityNodeInfo>()
        val screenNodes = mutableListOf<ScreenNode>()
        val treeBuilder = StringBuilder()

        val roots = mutableListOf<AccessibilityNodeInfo>()
        windows?.forEach { win ->
            win.root?.let { roots.add(it) }
        }
        if (roots.isEmpty()) {
            rootInActiveWindow?.let { roots.add(it) }
        }

        val activePkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        for (root in roots) {
            collectTree(root, 0, nodeInfos, screenNodes, treeBuilder, maxNodes)
            if (screenNodes.size >= maxNodes) break
        }
        lastSnapshotNodes = nodeInfos
        return UiSnapshot(
            packageName = activePkg,
            nodes = screenNodes,
            treeText = treeBuilder.toString().trim()
        )
    }

    private fun collectTree(
        node: AccessibilityNodeInfo?,
        depth: Int,
        nodeInfos: MutableList<AccessibilityNodeInfo>,
        out: MutableList<ScreenNode>,
        tree: StringBuilder,
        maxNodes: Int
    ) {
        if (node == null || out.size >= maxNodes) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val id = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
        val role = node.className?.toString()?.substringAfterLast('.').orEmpty()
        val isInteresting = text.isNotEmpty() || desc.isNotEmpty() ||
            node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable

        if (isInteresting && node.isVisibleToUser) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                val idx = out.size
                val sn = ScreenNode(
                    index = idx,
                    role = role.take(24),
                    text = text.take(80),
                    desc = desc.take(80),
                    id = id.take(40),
                    clickable = node.isClickable,
                    longClickable = node.isLongClickable,
                    scrollable = node.isScrollable,
                    editable = node.isEditable,
                    checked = node.isChecked,
                    depth = depth,
                    cx = rect.centerX(),
                    cy = rect.centerY()
                )
                out.add(sn)
                nodeInfos.add(node)

                val indent = "  ".repeat(depth.coerceAtMost(6))
                val flags = buildList {
                    if (sn.clickable) add("click")
                    if (sn.longClickable) add("long")
                    if (sn.editable) add("edit")
                    if (sn.scrollable) add("scroll")
                    if (sn.checked) add("checked")
                }.joinToString(",")
                tree.append(indent)
                    .append("#").append(idx)
                    .append(" [").append(sn.role).append("]")
                if (sn.text.isNotEmpty()) tree.append(" text=\"").append(sn.text).append("\"")
                if (sn.desc.isNotEmpty()) tree.append(" desc=\"").append(sn.desc).append("\"")
                if (sn.id.isNotEmpty()) tree.append(" id=").append(sn.id)
                tree.append(" @(").append(sn.cx).append(",").append(sn.cy).append(")")
                if (flags.isNotEmpty()) tree.append(" {").append(flags).append("}")
                tree.append('\n')
            }
        }
        for (i in 0 until node.childCount) {
            if (out.size >= maxNodes) break
            collectTree(node.getChild(i), depth + 1, nodeInfos, out, tree, maxNodes)
        }
    }

    suspend fun captureScreenshotBase64(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        orbOverlay?.setVisibleForCapture(false)
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        orbOverlay?.setVisibleForCapture(true)
                        val bmp = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        val software = bmp?.copy(Bitmap.Config.ARGB_8888, false)
                        result.hardwareBuffer.close()
                        val b64 = software?.let {
                            val baos = ByteArrayOutputStream()
                            val scaled = Bitmap.createScaledBitmap(
                                it,
                                540,
                                (540f * it.height / it.width).toInt().coerceAtLeast(1),
                                true
                            )
                            scaled.compress(Bitmap.CompressFormat.JPEG, 65, baos)
                            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                        }
                        if (cont.isActive) cont.resume(b64)
                    }

                    override fun onFailure(errorCode: Int) {
                        orbOverlay?.setVisibleForCapture(true)
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        }
    }

    fun executeAction(turn: ReActTurn): String {
        return when (turn.action.lowercase()) {
            "tap" -> performTap(turn, longPress = false)
            "long_press" -> performTap(turn, longPress = true)
            "swipe" -> {
                dispatchSwipe(turn.direction)
                "Swiped ${turn.direction}"
            }
            "input_text" -> performInputText(turn)
            "back" -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
                "Pressed Back"
            }
            "home" -> {
                performGlobalAction(GLOBAL_ACTION_HOME)
                "Pressed Home"
            }
            "recents" -> {
                performGlobalAction(GLOBAL_ACTION_RECENTS)
                "Opened Recents"
            }
            "notifications" -> {
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                "Opened Notifications"
            }
            "quick_settings" -> {
                performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                "Opened Quick Settings"
            }
            "open_app" -> launchAppByHint(turn.target)
            "open_url" -> openUrl(turn.target)
            "open_settings" -> openSystemSettings(turn.target)
            "notify" -> "Notify: ${turn.text.ifBlank { turn.target }}"
            "wait" -> "Waited for next UI tree observation"
            "done" -> turn.summary.ifBlank { "Goal completed" }
            else -> "No-op action '${turn.action}'"
        }
    }

    private fun findTargetNode(turn: ReActTurn): AccessibilityNodeInfo? {
        if (turn.nodeIndex in lastSnapshotNodes.indices) {
            return lastSnapshotNodes[turn.nodeIndex]
        }
        val needle = turn.target.trim()
        if (needle.isNotEmpty()) {
            return lastSnapshotNodes.firstOrNull { node ->
                val t = node.text?.toString().orEmpty()
                val d = node.contentDescription?.toString().orEmpty()
                val id = node.viewIdResourceName.orEmpty()
                t.contains(needle, true) || d.contains(needle, true) || id.contains(needle, true)
            }
        }
        return null
    }

    private fun performTap(turn: ReActTurn, longPress: Boolean): String {
        val node = findTargetNode(turn)
        if (node != null) {
            val action = if (longPress) {
                AccessibilityNodeInfo.ACTION_LONG_CLICK
            } else {
                AccessibilityNodeInfo.ACTION_CLICK
            }
            if (node.performAction(action)) {
                return "${if (longPress) "Long-clicked" else "Clicked"} node #${turn.nodeIndex} [${turn.target}]"
            }
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                dispatchTap(rect.centerX().toFloat(), rect.centerY().toFloat(), if (longPress) 700 else 80)
                return "${if (longPress) "Long-tapped" else "Tapped"} node bounds (${rect.centerX()}, ${rect.centerY()})"
            }
        }
        return if (turn.x > 0 && turn.y > 0) {
            dispatchTap(turn.x.toFloat(), turn.y.toFloat(), if (longPress) 700 else 80)
            "${if (longPress) "Long-tapped" else "Tapped"} (${turn.x}, ${turn.y}) [${turn.target}]"
        } else {
            "Could not find tap target '${turn.target}' (node #${turn.nodeIndex})"
        }
    }

    private fun performInputText(turn: ReActTurn): String {
        val targetNode = findTargetNode(turn)?.takeIf { it.isEditable }
            ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: lastSnapshotNodes.firstOrNull { it.isEditable }
        return if (targetNode != null) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, turn.text)
            }
            targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            "Typed '${turn.text}' into editable field"
        } else {
            "No editable field found on screen"
        }
    }

    private fun dispatchTap(x: Float, y: Float, durationMs: Long = 80) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun dispatchSwipe(direction: String) {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val cy = dm.heightPixels / 2f
        val path = Path().apply {
            when (direction.lowercase()) {
                "down" -> { moveTo(cx, cy - 360f); lineTo(cx, cy + 360f) }
                "left" -> { moveTo(cx + 360f, cy); lineTo(cx - 360f, cy) }
                "right" -> { moveTo(cx - 360f, cy); lineTo(cx + 360f, cy) }
                else -> { moveTo(cx, cy + 360f); lineTo(cx, cy - 360f) }
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 260)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun openUrl(rawUrl: String): String {
        val url = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) rawUrl else "https://$rawUrl"
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            "Opened URL $url"
        }.getOrElse { "Failed to open URL '$url': ${it.message}" }
    }

    private fun openSystemSettings(section: String): String {
        val action = when (section.lowercase()) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return runCatching {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opened system settings: $section"
        }.getOrElse { "Failed to open settings '$section': ${it.message}" }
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
            "App '$target' not matched by package name — use home + swipe up to open the App Drawer and tap '$target' directly"
        }
    }

    companion object {
        @Volatile
        var instance: NovaAccessibilityService? = null
    }
}
