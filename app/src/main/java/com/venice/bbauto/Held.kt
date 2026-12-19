package com.venice.bbauto

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF

object Held {

    /** Titik pusat sel-sel piece (satuan sel, relatif ke pojok kiri-atas bounding box). */
    fun centroidCells(p: Solver.Piece): FloatArray {
        var sx = 0f
        var sy = 0f
        for (c in p.cells) { sx += c[0] + 0.5f; sy += c[1] + 0.5f }
        return floatArrayOf(sx / p.cells.size, sy / p.cells.size)
    }

    /** Cari pusat piece yang sedang terangkat di bawah papan (selisih ref vs now, piksel terang & jenuh). */
    fun lifted(ref: Bitmap, now: Bitmap, board: RectF, cells: Int): FloatArray? {
        if (ref.width != now.width || ref.height != now.height) return null
        val cs = board.width() / Solver.W
        val t = (board.bottom - cs * 0.5f).toInt().coerceAtLeast(0)
        val b = now.height - 1
        val hsv = FloatArray(3)
        var n = 0
        var sx = 0.0
        var sy = 0.0
        var y = t
        while (y < b) {
            var x = 0
            while (x < now.width) {
                val c1 = ref.getPixel(x, y)
                val c2 = now.getPixel(x, y)
                val d = Math.abs(Color.red(c1) - Color.red(c2)) +
                        Math.abs(Color.green(c1) - Color.green(c2)) +
                        Math.abs(Color.blue(c1) - Color.blue(c2))
                if (d > 90) {
                    Color.colorToHSV(c2, hsv)
                    if (hsv[1] > 0.45f && hsv[2] > 0.65f) { n++; sx += x; sy += y }
                }
                x += 3
            }
            y += 3
        }
        val area = n * 9f
        val exp = cells * cs * cs
        if (n == 0 || area < exp * 0.4f || area > exp * 2.2f) return null
        return floatArrayOf((sx / n).toFloat(), (sy / n).toFloat())
    }
}
