package com.venice.bbauto

object Solver {
    const val W = 8
    const val H = 8
    private const val K = 16

    data class Piece(val cells: List<IntArray>, val w: Int, val h: Int, val slot: Int, val cx: Float = 0f, val cy: Float = 0f)
    data class Move(val piece: Piece, val x: Int, val y: Int)

    private fun fits(b: IntArray, p: Piece, x: Int, y: Int): Boolean {
        if (x + p.w > W || y + p.h > H) return false
        for (c in p.cells) if (b[(y + c[1]) * W + x + c[0]] >= 0) return false
        return true
    }

    private fun place(b: IntArray, p: Piece, x: Int, y: Int): Pair<IntArray, Int> {
        val nb = b.copyOf()
        for (c in p.cells) nb[(y + c[1]) * W + x + c[0]] = 1
        val rows = ArrayList<Int>()
        val cols = ArrayList<Int>()
        for (yy in 0 until H) { var f = true; for (xx in 0 until W) if (nb[yy * W + xx] < 0) { f = false; break }; if (f) rows.add(yy) }
        for (xx in 0 until W) { var f = true; for (yy in 0 until H) if (nb[yy * W + xx] < 0) { f = false; break }; if (f) cols.add(xx) }
        for (yy in rows) for (xx in 0 until W) nb[yy * W + xx] = -1
        for (xx in cols) for (yy in 0 until H) nb[yy * W + xx] = -1
        return nb to (rows.size + cols.size)
    }

    private fun evaluate(b: IntArray, lines: Int): Double {
        var filled = 0; var adj = 0; var holes = 0
        for (y in 0 until H) for (x in 0 until W) {
            val i = y * W + x
            if (b[i] >= 0) {
                filled++
                if (x > 0 && b[i - 1] >= 0) adj++
                if (x < W - 1 && b[i + 1] >= 0) adj++
                if (y > 0 && b[i - W] >= 0) adj++
                if (y < H - 1 && b[i + W] >= 0) adj++
            } else {
                for (yy in y - 1 downTo 0) if (b[yy * W + x] >= 0) { holes++; break }
            }
        }
        var s = adj * 0.7 - filled * 1.35 - holes * 7.0 + lines * 34.0
        if (lines == 2) s += 26.0
        if (lines >= 3) s += 74.0
        return s
    }

    private class St(val b: IntArray, val rem: List<Int>, val score: Double, val plan: List<Move>)

    fun solve(board: IntArray, pieces: List<Piece>): List<Move>? {
        if (pieces.isEmpty()) return null
        var states = listOf(St(board.copyOf(), pieces.indices.toList(), 0.0, emptyList()))
        var best: List<Move>? = null
        var bestScore = -1e9
        for (d in pieces.indices) {
            val next = ArrayList<St>()
            for (st in states) for (pi in st.rem) {
                val p = pieces[pi]
                for (y in 0..H - p.h) for (x in 0..W - p.w) {
                    if (!fits(st.b, p, x, y)) continue
                    val (nb, lines) = place(st.b, p, x, y)
                    next.add(St(nb, st.rem.filter { it != pi }, st.score + evaluate(nb, lines), st.plan + Move(p, x, y)))
                }
            }
            if (next.isEmpty()) break
            next.sortByDescending { it.score }
            states = next.take(K)
            if (states[0].score > bestScore) { bestScore = states[0].score; best = states[0].plan }
        }
        return best
    }
}
