package ai.venice.bbauto

object Solver {
    const val N = 8
    const val K = 70

    class Piece(val w: Int, val h: Int, val cells: List<IntArray>) {
        var cx = 0
        var cy = 0
    }

    class Step(val pi: Int, val x: Int, val y: Int)

    private class Node(val b: IntArray, val rem: MutableList<Int>, val steps: List<Step>, val lines: Int) {
        var sc = 0.0
    }

    private fun placements(b: IntArray, p: Piece): List<IntArray> {
        val out = ArrayList<IntArray>()
        if (p.w > N || p.h > N) return out
        for (y in 0..N - p.h) for (x in 0..N - p.w) {
            var ok = true
            for (c in p.cells) if (b[(y + c[1]) * N + x + c[0]] != 0) { ok = false; break }
            if (ok) out.add(intArrayOf(x, y))
        }
        return out
    }

    private fun clearLines(b: IntArray): Int {
        val rows = ArrayList<Int>()
        val cols = ArrayList<Int>()
        for (y in 0 until N) {
            var f = true
            for (x in 0 until N) if (b[y * N + x] == 0) { f = false; break }
            if (f) rows.add(y)
        }
        for (x in 0 until N) {
            var f = true
            for (y in 0 until N) if (b[y * N + x] == 0) { f = false; break }
            if (f) cols.add(x)
        }
        for (y in rows) for (x in 0 until N) b[y * N + x] = 0
        for (x in cols) for (y in 0 until N) b[y * N + x] = 0
        return rows.size + cols.size
    }

    private fun score(n: Node, pieces: List<Piece?>): Double {
        var sc = n.lines * 260.0
        if (n.rem.isEmpty()) sc += 230.0
        for (ri in n.rem) {
            val p = pieces[ri] ?: continue
            if (placements(n.b, p).isEmpty()) sc -= 520.0
        }
        var holes = 0
        var adj = 0
        var edge = 0
        for (y in 0 until N) for (x in 0 until N) {
            val i = y * N + x
            if (n.b[i] == 0) {
                var above = false
                var yy = y - 1
                while (yy >= 0) {
                    if (n.b[yy * N + x] != 0) { above = true; break }
                    yy--
                }
                if (above) holes++
                if (x > 0 && n.b[i - 1] == 0) adj++
                if (y > 0 && n.b[i - N] == 0) adj++
            } else if (x == 0 || x == N - 1 || y == 0 || y == N - 1) {
                edge++
            }
        }
        return sc - holes * 22.0 - adj * 1.6 + edge * 1.2
    }

    fun solve(board: IntArray, have: List<Int>, pieces: List<Piece?>): List<Step> {
        var beam = ArrayList<Node>()
        beam.add(Node(board.copyOf(), ArrayList(have), emptyList(), 0))
        for (d in 0 until have.size) {
            val next = ArrayList<Node>()
            for (s in beam) for (ri in 0 until s.rem.size) {
                val p = pieces[s.rem[ri]] ?: continue
                for (q in placements(s.b, p)) {
                    val nb = s.b.copyOf()
                    for (c in p.cells) nb[(q[1] + c[1]) * N + q[0] + c[0]] = 1
                    val cl = clearLines(nb)
                    val rem2 = ArrayList(s.rem)
                    rem2.removeAt(ri)
                    next.add(Node(nb, rem2, s.steps + Step(s.rem[ri], q[0], q[1]), s.lines + cl))
                }
            }
            if (next.isEmpty()) break
            for (n in next) n.sc = score(n, pieces)
            next.sortByDescending { it.sc }
            beam = ArrayList(next.take(K))
        }
        return beam.firstOrNull()?.steps ?: emptyList()
    }
}
