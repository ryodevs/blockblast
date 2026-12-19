package com.venice.bbauto

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF

object Vision {

    private fun score(bmp: Bitmap, cx: Int, cy: Int): Float {
        var best = 0f
        for (dy in -2..2 step 2) for (dx in -2..2 step 2) {
            val x = (cx + dx).coerceIn(0, bmp.width - 1)
            val y = (cy + dy).coerceIn(0, bmp.height - 1)
            val hsv = FloatArray(3)
            Color.colorToHSV(bmp.getPixel(x, y), hsv)
            val v = if (hsv[1] > 0.22f) hsv[2] else hsv[2] * 0.45f
            if (v > best) best = v
        }
        return best
    }

    fun readBoard(bmp: Bitmap, r: RectF, th: Float): IntArray {
        val out = IntArray(Solver.W * Solver.H) { -1 }
        val cw = r.width() / Solver.W
        val ch = r.height() / Solver.H
        for (y in 0 until Solver.H) for (x in 0 until Solver.W) {
            val cx = (r.left + (x + 0.5f) * cw).toInt()
            val cy = (r.top + (y + 0.5f) * ch).toInt()
            if (score(bmp, cx, cy) > th) out[y * Solver.W + x] = 1
        }
        return out
    }

    fun readPieces(bmp: Bitmap, r: RectF, th: Float): List<Solver.Piece> {
        val res = ArrayList<Solver.Piece>()
        val slotW = r.width() / 3f
        for (slot in 0 until 3) {
            val left = r.left + slot * slotW
            val cols = 5
            val rows = 5
            val grid = Array(rows) { BooleanArray(cols) }
            val cw = slotW / cols
            val ch = r.height() / rows
            var minX = cols; var maxX = -1; var minY = rows; var maxY = -1
            for (gy in 0 until rows) for (gx in 0 until cols) {
                val cx = (left + (gx + 0.5f) * cw).toInt()
                val cy = (r.top + (gy + 0.5f) * ch).toInt()
                if (score(bmp, cx, cy) > th) {
                    grid[gy][gx] = true
                    if (gx < minX) minX = gx
                    if (gx > maxX) maxX = gx
                    if (gy < minY) minY = gy
                    if (gy > maxY) maxY = gy
                }
            }
            if (maxX < 0) continue
            val cells = ArrayList<IntArray>()
            for (gy in minY..maxY) for (gx in minX..maxX) if (grid[gy][gx]) cells.add(intArrayOf(gx - minX, gy - minY))
            if (cells.size !in 1..12) continue
            res.add(Solver.Piece(cells, maxX - minX + 1, maxY - minY + 1, slot))
        }
        return res
    }
}
