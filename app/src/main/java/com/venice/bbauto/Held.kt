package com.venice.bbauto

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object Held {

    @Volatile var lastScore = 0f

    private fun lum(c: Int): Int = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10

    /** Piksel milik piece: lebih terang dari latar sebelumnya ATAU jenuh+terang (jalan di semua tema). */
    private fun pieceLike(c1: Int, c2: Int, hsv: FloatArray): Boolean {
        if (lum(c2) > lum(c1) + 45) return true
        Color.colorToHSV(c2, hsv)
        return hsv[1] > 0.45f && hsv[2] > 0.65f
    }

    /** Titik pusat sel-sel piece (satuan sel, relatif ke pojok kiri-atas bounding box). */
    fun centroidCells(p: Solver.Piece): FloatArray {
        var sx = 0f
        var sy = 0f
        for (c in p.cells) { sx += c[0] + 0.5f; sy += c[1] + 0.5f }
        return floatArrayOf(sx / p.cells.size, sy / p.cells.size)
    }

    /**
     * Cari posisi piece yang sedang ditahan di sekitar (tx,ty): template matching bentuk piece
     * terhadap piksel yang berubah (ref vs now), dengan penalti untuk piksel di luar bentuk.
     * Return pusat piece (px) atau null.
     */
    fun locate(ref: Bitmap, now: Bitmap, piece: Solver.Piece, cs: Float, tx: Float, ty: Float, minIn: Float = 0.25f): FloatArray? {
        lastScore = 0f
        if (ref.width != now.width || ref.height != now.height) return null
        val st = 4
        val rad = cs * 7f
        val x0 = max(0, (tx - rad).toInt())
        val y0 = max(0, (ty - rad).toInt())
        val x1 = min(now.width, (tx + rad).toInt())
        val y1 = min(now.height, (ty + rad).toInt())
        val w = (x1 - x0) / st
        val h = (y1 - y0) / st
        if (w < 10 || h < 10) return null
        val iw = w + 1
        val ii = IntArray(iw * (h + 1))
        val hsv = FloatArray(3)
        for (j in 0 until h) {
            var row = 0
            for (i in 0 until w) {
                val x = x0 + i * st
                val y = y0 + j * st
                val c1 = ref.getPixel(x, y)
                val c2 = now.getPixel(x, y)
                val d = abs(Color.red(c1) - Color.red(c2)) +
                        abs(Color.green(c1) - Color.green(c2)) +
                        abs(Color.blue(c1) - Color.blue(c2))
                if (d > 70 && pieceLike(c1, c2, hsv)) row++
                ii[(j + 1) * iw + i + 1] = ii[j * iw + i + 1] + row
            }
        }

        fun box(l: Float, t: Float, r: Float, b: Float): Int {
            val a = ((l - x0) / st).toInt().coerceIn(0, w)
            val c = ((r - x0) / st).toInt().coerceIn(0, w)
            val e = ((t - y0) / st).toInt().coerceIn(0, h)
            val f = ((b - y0) / st).toInt().coerceIn(0, h)
            if (c <= a || f <= e) return 0
            return ii[f * iw + c] - ii[e * iw + c] - ii[f * iw + a] + ii[e * iw + a]
        }

        val mc = centroidCells(piece)
        val n = piece.cells.size
        val dxs = FloatArray(n) { (piece.cells[it][0] + 0.5f - mc[0]) * cs }
        val dys = FloatArray(n) { (piece.cells[it][1] + 0.5f - mc[1]) * cs }
        var minDx = dxs[0]; var maxDx = dxs[0]; var minDy = dys[0]; var maxDy = dys[0]
        for (k in 1 until n) {
            if (dxs[k] < minDx) minDx = dxs[k]
            if (dxs[k] > maxDx) maxDx = dxs[k]
            if (dys[k] < minDy) minDy = dys[k]
            if (dys[k] > maxDy) maxDy = dys[k]
        }

        val half = cs / 2f
        val pad = cs * 0.35f
        val total = n * (cs / st) * (cs / st)
        val span = cs * 5f
        var best = -1e9f
        var bgx = tx
        var bgy = ty
        var bin = 0f
        var gy = ty - span
        while (gy <= ty + span) {
            var gx = tx - span
            while (gx <= tx + span) {
                var inSum = 0
                for (k in 0 until n) {
                    inSum += box(gx + dxs[k] - half, gy + dys[k] - half, gx + dxs[k] + half, gy + dys[k] + half)
                }
                val all = box(gx + minDx - half - pad, gy + minDy - half - pad, gx + maxDx + half + pad, gy + maxDy + half + pad)
                val inF = inSum / total
                val outF = (all - inSum) / total
                val s = inF - 0.5f * outF
                if (s > best) { best = s; bgx = gx; bgy = gy; bin = inF }
                gx += st
            }
            gy += st
        }
        lastScore = bin
        if (bin < minIn) return null
        return floatArrayOf(bgx, bgy)
    }
}
