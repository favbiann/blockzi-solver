package com.blockzi.solver

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BlockziAccessibilityService : AccessibilityService() {
    companion object { var instance: BlockziAccessibilityService? = null }
    override fun onServiceConnected() { super.onServiceConnected(); instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { instance = null; super.onDestroy() }

    fun dragPiece(x1: Float, y1: Float, x2: Float, y2: Float) {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val holdPath = Path().apply { moveTo(x2, y2); lineTo(x2 + 1f, y2) }
        val strokeMove = GestureDescription.StrokeDescription(path, 0L, 340L, true)
        val strokeHold = strokeMove.continueStroke(holdPath, 340L, 180L, false)
        val gesture = GestureDescription.Builder().addStroke(strokeHold).build()
        val latch = CountDownLatch(1)
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { latch.countDown() }
            override fun onCancelled(g: GestureDescription?) { latch.countDown() }
        }, null)
        latch.await(1200, TimeUnit.MILLISECONDS)
    }
}
