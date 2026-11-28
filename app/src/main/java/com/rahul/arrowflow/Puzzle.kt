package com.rahul.arrowflow

import java.util.Random

val DX = intArrayOf(0, 1, 0, -1)   // 0 up, 1 right, 2 down, 3 left
val DY = intArrayOf(-1, 0, 1, 0)

class Arrow(val id: Int, val cells: IntArray, val dir: Int)   // cells: tail -> head (cell indices)

class Puzzle(val cols: Int, val rows: Int, val arrows: List<Arrow>) {
    /** Cells ahead of the head until the board edge. */
    fun ray(a: Arrow): IntArray {
        val head = a.cells.last()
        var x = head % cols + DX[a.dir]; var y = head / cols + DY[a.dir]
        val out = ArrayList<Int>()
        while (x in 0 until cols && y in 0 until rows) { out.add(y * cols + x); x += DX[a.dir]; y += DY[a.dir] }
        return out.toIntArray()
    }
}

/** Mutable play state: which cells are occupied by which live arrow. */
class Board(val p: Puzzle) {
    val occ = IntArray(p.cols * p.rows) { -1 }
    val alive = BooleanArray(p.arrows.size) { true }
    var left = p.arrows.size

    init { for (a in p.arrows) for (c in a.cells) occ[c] = a.id }

    /** Returns the id of the first live arrow blocking `a`, or -1 if free. */
    fun blocker(a: Arrow): Int { for (c in p.ray(a)) if (occ[c] != -1) return occ[c]; return -1 }
    fun isFree(a: Arrow) = alive[a.id] && blocker(a) == -1

    fun remove(a: Arrow) {
        if (!alive[a.id]) return
        alive[a.id] = false; left--
        for (c in a.cells) occ[c] = -1
    }
    fun freeArrows() = p.arrows.filter { isFree(it) }
}

object Gen {
    class Spec(val cols: Int, val rows: Int, val fill: Float, val maxLen: Int, val straight: Float, val block: Float, val minRay: Int = 1)

    fun specForLevel(level: Int): Spec {
        val n = level - 1
        val cols = minOf(11, 5 + n / 4)
        val rows = minOf(15, 6 + n / 3)
        val fill = minOf(0.88f, 0.55f + n * 0.008f)
        val maxLen = minOf(9, 3 + n / 5)
        return Spec(cols, rows, fill, maxLen, 0.55f, minOf(0.9f, 0.25f + n * 0.012f), minOf(5, 1 + n / 6))
    }
    fun dailySpec() = Spec(10, 14, 0.88f, 8, 0.5f, 0.8f, 4)

    fun make(spec: Spec, seed: Long): Puzzle {
        val rnd = Random(seed)
        val cols = spec.cols; val rows = spec.rows; val total = cols * rows
        val occ = BooleanArray(total)
        val onRay = BooleanArray(total)
        val arrows = ArrayList<Arrow>()
        var filled = 0
        var attempts = 0
        val target = (total * spec.fill).toInt()
        while (filled < target && attempts < 30000) {
            attempts++
            var start = rnd.nextInt(total)
            if (rnd.nextFloat() < spec.block) {
                for (k in 0 until 40) { val c = rnd.nextInt(total); if (!occ[c] && onRay[c]) { start = c; break } }
            }
            if (occ[start]) continue
            val len = 2 + rnd.nextInt(spec.maxLen - 1)
            val path = ArrayList<Int>(); path.add(start)
            var d = rnd.nextInt(4)
            var lastDir = -1
            while (path.size < len) {
                val order = ArrayList<Int>()
                if (lastDir >= 0 && rnd.nextFloat() < spec.straight) order.add(lastDir)
                val rest = (0..3).shuffled(rnd).filter { it != lastDir }
                order.addAll(rest); if (lastDir >= 0 && order.none { it == lastDir }) order.add(lastDir)
                var moved = false
                val cur = path.last()
                for (cand in order) {
                    val nx = cur % cols + DX[cand]; val ny = cur / cols + DY[cand]
                    if (nx !in 0 until cols || ny !in 0 until rows) continue
                    val ni = ny * cols + nx
                    if (occ[ni] || path.contains(ni)) continue
                    path.add(ni); lastDir = cand; moved = true; break
                }
                if (!moved) break
            }
            if (path.size < 2) continue
            d = lastDir
            // ray from head must be free of existing arrows and of own body
            var x = path.last() % cols + DX[d]; var y = path.last() / cols + DY[d]
            var ok = true
            var rayLen = 0
            while (x in 0 until cols && y in 0 until rows) {
                val i = y * cols + x
                if (occ[i] || path.contains(i)) { ok = false; break }
                x += DX[d]; y += DY[d]; rayLen++
            }
            if (!ok) continue
            if (rayLen < spec.minRay && rnd.nextFloat() > 0.12f) continue
            for (c in path) occ[c] = true
            run { var rx = path.last() % cols + DX[d]; var ry = path.last() / cols + DY[d]
                while (rx in 0 until cols && ry in 0 until rows) { onRay[ry * cols + rx] = true; rx += DX[d]; ry += DY[d] } }
            filled += path.size
            arrows.add(Arrow(arrows.size, path.toIntArray(), d))
        }
        return Puzzle(cols, rows, arrows)
    }
}
