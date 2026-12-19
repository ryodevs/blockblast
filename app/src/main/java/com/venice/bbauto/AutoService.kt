package com.venice.bbauto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class AutoService : AccessibilityService() {

    companion object {
        @Volatile var instance: AutoService? = null
        @Volatile var running = false
        var threshold = 0.45f
        var delayMs = 800L
    }

    private var worker: Thread? = null

    override fun onServiceConnected() { instance = this }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() { stop(); instance = null; super.onDestroy() }

    fun start() {
        if (running) return
        running = true
        worker = Thread {
            while (running) {
                var wait = 400L
                try { wait = tick() } catch (_: Throwable) {}
                Thread.sleep(wait)
            }
        }.also { it.start() }
    }

    fun stop() { running = false }

    private fun tick(): Long {
        val bmp = CaptureService.frame() ?: return 300
        val board = Calib.board(this) ?: return 500
        val tray = Calib.tray(this) ?: return 500

        val cells = Vision.readBoard(bmp, board, threshold)
        if (cells.count { it >= 0 } == 0) return 700
        val pieces = Vision.readPieces(bmp, tray, threshold)
        if (pieces.isEmpty()) return 700

        val plan = Solver.solve(cells, pieces) ?: return 1500
        val m = plan.first()
        val cs = board.width() / Solver.W
        val sx = tray.left + tray.width() * (m.piece.slot + 0.5f) / 3f
        val sy = tray.centerY()
        val tx = board.left + (m.x + m.piece.w / 2f) * cs
        val ty = board.top + (m.y + m.piece.h / 2f) * cs

        drag(sx, sy, tx, ty)
        return delayMs
    }

    private fun drag(x1: Float, y1: Float, x2: Float, y2: Float) {
        val path = Path()
        path.moveTo(x1, y1)
        path.lineTo((x1 + x2) / 2f, (y1 + y2) / 2f)
        path.lineTo(x2, y2)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 280))
            .build()
        dispatchGesture(g, null, null)
    }
}
