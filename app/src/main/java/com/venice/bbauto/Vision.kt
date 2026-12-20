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

    private fun isBlock(c: Int, bg: Int, bgL: Int): Boolean {
        val d = kotlin.math.abs(Color.red(c) - Color.red(bg)) +
                kotlin.math.abs(Color.green(c) - Color.green(bg)) +
                kotlin.math.abs(Color.blue(c) - Color.blue(bg))
        return d > 55 && lum(c) > bgL - 8
    }

    private fun med(a: IntArray): Int {
        val b = a.sorted()
        return b[b.size / 2]
    }

    private fun trayBg(bmp: Bitmap, r: RectF): Int {
        val xs = floatArrayOf(r.left + 12f, r.centerX(), r.right - 12f)
        val ys = floatArrayOf(r.top + 12f, r.bottom - 12f)
        val rs = IntArray(6)
        val gs = IntArray(6)
        val bs = IntArray(6)
        var k = 0
        for (y in ys) for (x in xs) {
            val c = bmp.getPixel(x.toInt().coerceIn(0, bmp.width - 1), y.toInt().coerceIn(0, bmp.height - 1))
            rs[k] = Color.red(c); gs[k] = Color.green(c); bs[k] = Color.blue(c)
            k++
        }
        return Color.rgb(med(rs), med(gs), med(bs))
    }

    /** Baca piece di tray lewat bounding box piksel (tidak bergantung grid/Sens). */
    fun readPieces(bmp: Bitmap, r: RectF, th: Float): List<Solver.Piece> {
        val res = ArrayList<Solver.Piece>()
        val u = r.width() / Solver.W * 0.4375f
        val bg = trayBg(bmp, r)
        val bgL = lum(bg)
        val slotW = r.width() / 3f
        val st = 2
        for (slot in 0 until 3) {
            val x0 = (r.left + slot * slotW + slotW * 0.04f).toInt().coerceAtLeast(0)
            val x1 = (r.left + (slot + 1) * slotW - slotW * 0.04f).toInt().coerceAtMost(bmp.width - 1)
            val y0 = (r.top + 6f).toInt().coerceAtLeast(0)
            val y1 = (r.bottom - 6f).toInt().coerceAtMost(bmp.height - 1)
            val mw = (x1 - x0) / st + 1
            val mh = (y1 - y0) / st + 1
            if (mw < 4 || mh < 4) continue
            val mask = BooleanArray(mw * mh)
            val colCnt = IntArray(mw)
            val rowCnt = IntArray(mh)
            for (j in 0 until mh) for (i in 0 until mw) {
                if (isBlock(bmp.getPixel(x0 + i * st, y0 + j * st), bg, bgL)) {
                    mask[j * mw + i] = true
                    colCnt[i]++
                    rowCnt[j]++
                }
            }
            var ci0 = -1; var ci1 = -1
            for (i in 0 until mw) if (colCnt[i] >= 3) { if (ci0 < 0) ci0 = i; ci1 = i }
            var rj0 = -1; var rj1 = -1
            for (j in 0 until mh) if (rowCnt[j] >= 3) { if (rj0 < 0) rj0 = j; rj1 = j }
            if (ci0 < 0 || rj0 < 0) continue
            val bw = (ci1 - ci0 + 1) * st.toFloat()
            val bh = (rj1 - rj0 + 1) * st.toFloat()
            if (bw < u * 0.6f || bh < u * 0.6f) continue
            val wc = Math.round(bw / u)
            val hc = Math.round(bh / u)
            if (wc < 1 || hc < 1 || wc > 5 || hc > 5) continue
            val ux = bw / wc
            val uy = bh / hc
            val px0 = ci0 * st.toFloat()
            val py0 = rj0 * st.toFloat()
            val cells = ArrayList<IntArray>()
            for (gy in 0 until hc) for (gx in 0 until wc) {
                val cxm = px0 + (gx + 0.5f) * ux
                val cym = py0 + (gy + 0.5f) * uy
                val hx = maxOf(2f, ux * 0.25f)
                val hy = maxOf(2f, uy * 0.25f)
                var hit = 0
                var tot = 0
                var yy = cym - hy
                while (yy <= cym + hy) {
                    var xx = cxm - hx
                    while (xx <= cxm + hx) {
                        val ii = (xx / st).toInt().coerceIn(0, mw - 1)
                        val jj = (yy / st).toInt().coerceIn(0, mh - 1)
                        tot++
                        if (mask[jj * mw + ii]) hit++
                        xx += st
                    }
                    yy += st
                }
                if (tot > 0 && hit * 100 / tot > 40) cells.add(intArrayOf(gx, gy))
            }
            if (cells.size !in 1..15) continue
            res.add(Solver.Piece(cells, wc, hc, slot, x0 + px0 + bw / 2f, y0 + py0 + bh / 2f))
        }
        return res
    }
}
