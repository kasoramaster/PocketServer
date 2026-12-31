package com.noizelabs.pocketserver

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

// Read only: captures text when asked. It never taps, types or records.
class ScreenReader : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { instance = null; return false }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun read(): String {
        val out = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || out.length > 6000 || n.isPassword || !n.isVisibleToUser) return
            (n.text ?: n.contentDescription)?.let { if (it.isNotBlank()) out.appendLine(it) }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(rootInActiveWindow)
        return out.toString()
    }

    companion object { var instance: ScreenReader? = null }
}
