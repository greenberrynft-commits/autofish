package com.pw.autofish

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class TapService : AccessibilityService() {
    companion object { var i: TapService? = null }
    override fun onServiceConnected() { i = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { i = null; super.onDestroy() }

    fun tap(x: Float, y: Float, hold: Long = 0) {
        val p = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, if (hold > 0) hold else 1))
            .build()
        dispatchGesture(g, null, null)
    }
}
