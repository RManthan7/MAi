package com.mai.assistant.actions

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.mai.assistant.data.ActionOutcome

/**
 * Optional, user-enabled Accessibility Service providing safe UI control for voice/text:
 * back, home, recents, scroll up/down, tap visible text, type into focused input, and screen summary.
 */
class MaiAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun performNav(kind: String): ActionOutcome {
        val action = when (kind.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            else -> return ActionOutcome(false, "Unknown navigation action '$kind'.")
        }
        val ok = performGlobalAction(action)
        return ActionOutcome(ok, if (ok) "Performed $kind." else "Could not perform $kind.")
    }

    fun scroll(up: Boolean): ActionOutcome {
        val metrics = resources.displayMetrics
        val cx = metrics.widthPixels / 2f
        val startY = metrics.heightPixels * (if (up) 0.30f else 0.75f)
        val endY = metrics.heightPixels * (if (up) 0.75f else 0.30f)

        val path = Path().apply {
            moveTo(cx, startY)
            lineTo(cx, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 280L))
            .build()
        val ok = dispatchGesture(gesture, null, null)
        return ActionOutcome(ok, if (ok) (if (up) "Scrolled up." else "Scrolled down.") else "Scroll gesture failed.")
    }

    fun tapText(query: String): ActionOutcome {
        val root = rootInActiveWindow ?: return ActionOutcome(false, "Cannot inspect current screen.")
        val target = query.trim().lowercase()
        if (target.isEmpty()) return ActionOutcome(false, "Empty tap target.")

        val found = findNodeByText(root, target)
            ?: return ActionOutcome(false, "No visible button or text matching '$query'.")

        var clickable: AccessibilityNodeInfo? = found
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        val node = clickable ?: found
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return ActionOutcome(ok, if (ok) "Tapped '$query'." else "Found '$query', but it could not be clicked.")
    }

    fun typeIntoFocused(text: String): ActionOutcome {
        val root = rootInActiveWindow ?: return ActionOutcome(false, "Cannot inspect current screen.")
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditable(root)
            ?: return ActionOutcome(false, "No focused input field found.")

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return ActionOutcome(ok, if (ok) "Typed text into input field." else "Could not type into input field.")
    }

    fun summarizeScreen(): ActionOutcome {
        val root = rootInActiveWindow ?: return ActionOutcome(false, "No active window available.")
        val collected = LinkedHashSet<String>()
        collectText(root, collected, 18)
        return if (collected.isEmpty()) {
            ActionOutcome(false, "No readable text found on screen.")
        } else {
            ActionOutcome(true, "Screen summary: ${collected.joinToString(" • ")}")
        }
    }

    private fun findNodeByText(node: AccessibilityNodeInfo, targetLc: String): AccessibilityNodeInfo? {
        val text = node.text?.toString()?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        if ((text.isNotEmpty() && text.contains(targetLc)) || (desc.isNotEmpty() && desc.contains(targetLc))) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findNodeByText(child, targetLc)
            if (match != null) return match
        }
        return null
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findFirstEditable(child)
            if (match != null) return match
        }
        return null
    }

    private fun collectText(node: AccessibilityNodeInfo, out: MutableSet<String>, maxItems: Int) {
        if (out.size >= maxItems) return
        val t = node.text?.toString()?.trim().orEmpty()
        if (t.length in 2..80) {
            out.add(t)
        } else {
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            if (d.length in 2..80) out.add(d)
        }
        for (i in 0 until node.childCount) {
            if (out.size >= maxItems) break
            node.getChild(i)?.let { collectText(it, out, maxItems) }
        }
    }

    companion object {
        @Volatile
        var instance: MaiAccessibilityService? = null

        fun isEnabled(): Boolean = instance != null
    }
}
