package com.venice.bbauto

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.sqrt

object Vision {

    private fun score(bmp: Bitmap, cx: Int, cy: Int): Float {
        var best = 0f
        val hsv = FloatArray(3)
        for (dy in -2..2 step 2) for (dx in -2..2 step 2) {
            val x = (cx + dx).coerceIn(0, bmp.width - 1)
            val y = (cy + dy).coerceIn(0, bmp.height - 1)
            Color.colorToHSV(bmp.getPixel(x, y), hsv)
            val v = if (hsv[1] > 0.22f) hsv[2] else hsv[2] * 0.45f
            if (v > best) best = v
        }
        return best
    }

    /** Cari papan 8x8 otomatis lewat kepadatan tepi (grid + blok), tray diturunkan dari papan. */
    fun detect(bmp: Bitmap): Pair<RectF, RectF>? {
        val st = 4
        val w = bmp.width / st
        val h = bmp.height / st
        if (w < 60 || h < 60) return null
        val full = IntArray(bmp.width * bmp.height)
        bmp.getPixels(full, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val g = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val c = full[(y * st) * bmp.width + x * st]
            g[y * w + x] = (((c shr 16) and 255) * 3 + ((c shr 8) and 255) * 6 + (c and 255)) / 10
        }
        val iw = w + 1
        val ii = IntArray(iw * (h + 1))
        for (y in 0 until h) {
            var row = 0
            for (x in 0 until w) {
                val i = y * w + x
                val e = abs(g[i] - (if (x + 1 < w) g[i + 1] else g[i])) +
                        abs(g[i] - (if (y + 1 < h) g[i + w] else g[i]))
                if (e > 14) row++
                ii[(y + 1) * iw + x + 1] = ii[y * iw + x + 1] + row
            }
        }
        fun area(x0: Int, y0: Int, x1: Int, y1: Int): Int =
            ii[y1 * iw + x1] - ii[y0 * iw + x1] - ii[y1 * iw + x0] + ii[y0 * iw + x0]

        var best = -1f
        var bx = 0
        var by = 0
        var bs = 0
        for (k in 0..10) {
            val side = (w * (0.80f + 0.02f * k)).toInt()
            if (side >= h) continue
            var y = 0
            while (y + side <= h) {
                var x = 0
                while (x + side <= w) {
                    val s = area(x, y, x + side, y + side).toFloat() / (side * side) * sqrt(side.toFloat())
                    if (s > best) { best = s; bx = x; by = y; bs = side }
                    x += 2
                }
                y += 2
            }
        }
        if (bs == 0) return null
        val board = RectF((bx * st).toFloat(), (by * st).toFloat(), ((bx + bs) * st).toFloat(), ((by + bs) * st).toFloat())
        val side = board.width()
        val top = board.bottom + side * 0.05f
        val tray = RectF(board.left, top, board.right, top + side * 0.34f)
        if (tray.bottom > bmp.height) return null
        return board to tray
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
        val cols = 5
        val rows = 5
        val cw = slotW / cols
        val ch = r.height() / rows
        for (slot in 0 until 3) {
            val left = r.left + slot * slotW
            val grid = Array(rows) { BooleanArray(cols) }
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
            val pcx = left + (minX + (maxX - minX + 1) / 2f) * cw
            val pcy = r.top + (minY + (maxY - minY + 1) / 2f) * ch
            res.add(Solver.Piece(cells, maxX - minX + 1, maxY - minY + 1, slot, pcx, pcy))
        }
        return res
    }
}
