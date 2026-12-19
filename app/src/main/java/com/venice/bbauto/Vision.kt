package com.venice.bbauto

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF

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

    private fun lum(c: Int): Int =
        (((c shr 16) and 255) * 3 + ((c shr 8) and 255) * 6 + (c and 255)) / 10

    /** Papan = area gelap (navy) terbesar vs background yang lebih terang. Tray diturunkan dari papan. */
    fun detect(bmp: Bitmap): Pair<RectF, RectF>? {
        val st = 4
        val w = bmp.width / st
        val h = bmp.height / st
        if (w < 60 || h < 60) return null

        val ys = intArrayOf(bmp.height * 3 / 10, bmp.height / 2, bmp.height * 7 / 10)
        val samples = ys.map { lum(bmp.getPixel(3, it)) }.sorted()
        val limit = samples[1] * 0.75f

        val dark = BooleanArray(w * h)
        val row = IntArray(h)
        for (y in 0 until h) for (x in 0 until w) {
            if (lum(bmp.getPixel(x * st, y * st)) < limit) { dark[y * w + x] = true; row[y]++ }
        }

        val rowMin = w * 0.2f
        var bestLen = 0
        var bTop = 0
        var bBot = 0
        var y = 0
        while (y < h) {
            if (row[y] > rowMin) {
                val s = y
                var e = y
                var gap = 0
                var yy = y + 1
                while (yy < h && gap <= 10) {
                    if (row[yy] > rowMin) { e = yy; gap = 0 } else gap++
                    yy++
                }
                if (e - s > bestLen) { bestLen = e - s; bTop = s; bBot = e }
                y = e + 1
            } else y++
        }
        if (bestLen < h / 6) return null

        val col = IntArray(w)
        for (yy in bTop..bBot) for (x in 0 until w) if (dark[yy * w + x]) col[x]++
        val colMin = (bBot - bTop + 1) * 0.2f
        var l = -1
        var r = -1
        for (x in 0 until w) if (col[x] > colMin) { if (l < 0) l = x; r = x }
        if (l < 0 || r - l < w / 2) return null

        val left = (l * st).toFloat()
        val right = ((r + 1) * st).toFloat()
        val side = right - left
        val top = (bTop * st).toFloat()
        val board = RectF(left, top, right, top + side)

        val slotW = side / 3f
        val cy = board.bottom + side * 0.28f
        val tray = RectF(left, cy - slotW / 2f, right, cy + slotW / 2f)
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
        val pc = r.width() / Solver.W * 0.43f
        val n = 5
        val oy = r.centerY() - n * pc / 2f
        for (slot in 0 until 3) {
            val ox = r.left + (slot + 0.5f) * slotW - n * pc / 2f
            val grid = Array(n) { BooleanArray(n) }
            var minX = n; var maxX = -1; var minY = n; var maxY = -1
            for (gy in 0 until n) for (gx in 0 until n) {
                val cx = (ox + (gx + 0.5f) * pc).toInt()
                val cy = (oy + (gy + 0.5f) * pc).toInt()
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
            val pcx = ox + (minX + (maxX - minX + 1) / 2f) * pc
            val pcy = oy + (minY + (maxY - minY + 1) / 2f) * pc
            res.add(Solver.Piece(cells, maxX - minX + 1, maxY - minY + 1, slot, pcx, pcy))
        }
        return res
    }
}
