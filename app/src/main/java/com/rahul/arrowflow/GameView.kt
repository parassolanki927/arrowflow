package com.rahul.arrowflow

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import java.time.LocalDate
import kotlin.math.*

class GameView(context: Context) : View(context) {

    private class Btn(val r: RectF, val title: String, val sub: String, val primary: Boolean, val onClick: () -> Unit)
    private class Esc(val a: Arrow, val pts: List<PointF>, val cum: FloatArray, val bodyLen: Float, val total: Float) { var s = 0f }

    private val d = resources.displayMetrics.density
    private val prefs = context.getSharedPreferences("arrowflow", Context.MODE_PRIVATE)
    private var level = prefs.getInt("level", 1)
    private var hints = prefs.getInt("hints", 3)
    private var streak = prefs.getInt("streak", 0)
    private var lastDaily = prefs.getInt("lastDaily", 0)

    private val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private val BG = Color.parseColor(if (dark) "#12151C" else "#F6F3EC")
    private val DOT = Color.parseColor(if (dark) "#2A2F3A" else "#D9D4C8")
    private val INK = Color.parseColor(if (dark) "#E8EAF0" else "#23262D")
    private val SOFT = Color.parseColor(if (dark) "#8C93A3" else "#7B7F88")
    private val PANEL = Color.parseColor(if (dark) "#1E232D" else "#FFFFFF")
    private val ACCENT = Color.parseColor("#FF6B3D")
    private val PALETTE = arrayOf("#2D3A4A", "#E4572E", "#17BEBB", "#F4A259", "#6C5B7B", "#3E7CB1", "#5E9C76", "#C06C84").map { Color.parseColor(it) }.toIntArray()

    private var screen = 0
    private var mode = 0
    private var puzzle: Puzzle? = null
    private var board: Board? = null
    private var lives = 3
    private var over = 0          // 0 playing, 1 win, 2 lose
    private var overDelay = 0f
    private val escaping = ArrayList<Esc>()
    private val shake = HashMap<Int, Float>()
    private val flash = HashMap<Int, Float>()
    private var hintId = -1; private var hintT = 0f
    private var toast = ""; private var toastT = 0f
    private var last = 0L

    private var cell = 1f; private var ox = 0f; private var oy = 0f
    private val btns = ArrayList<Btn>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private fun today(): Int { val t = LocalDate.now(); return t.year * 10000 + t.monthValue * 100 + t.dayOfMonth }
    private fun yesterday(): Int { val t = LocalDate.now().minusDays(1); return t.year * 10000 + t.monthValue * 100 + t.dayOfMonth }
    private fun save() { prefs.edit().putInt("level", level).putInt("hints", hints).putInt("streak", streak).putInt("lastDaily", lastDaily).apply() }
    private fun msg(t: String) { toast = t; toastT = 1.8f }

    private fun start(m: Int) {
        mode = m
        val pz = if (m == 0) Gen.make(Gen.specForLevel(level), level * 7919L + 13) else Gen.make(Gen.dailySpec(), today().toLong())
        puzzle = pz; board = Board(pz); lives = 3; over = 0; overDelay = 0f
        escaping.clear(); shake.clear(); flash.clear(); hintId = -1; screen = 1
    }

    // ---------------- loop ----------------
    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        var dt = if (last == 0L) 0f else (now - last) / 1e9f
        last = now; dt = min(dt, 0.04f)
        if (toastT > 0f) toastT -= dt
        c.drawColor(BG)
        btns.clear()
        if (screen == 0) drawMenu(c) else { update(dt); drawGame(c) }
        postInvalidateOnAnimation()
    }

    private fun update(dt: Float) {
        val b = board ?: return
        // escape animations
        val it = escaping.iterator()
        while (it.hasNext()) {
            val e = it.next()
            val remain = max(0f, (e.total - e.bodyLen) - e.s)
            val prog = (e.s / max(1f, e.total - e.bodyLen)).coerceIn(0f, 1f)
            e.s += cell * (7f + 40f * prog) * dt
            if (remain <= 0f || e.s >= e.total - e.bodyLen) it.remove()
        }
        for (k in shake.keys.toList()) { val v = shake[k]!! - dt; if (v <= 0f) shake.remove(k) else shake[k] = v }
        for (k in flash.keys.toList()) { val v = flash[k]!! - dt; if (v <= 0f) flash.remove(k) else flash[k] = v }
        if (hintT > 0f) { hintT -= dt; if (hintT <= 0f) hintId = -1 }
        if (over == 0) {
            if (lives <= 0) { overDelay += dt; if (overDelay > 0.7f) over = 2 }
            else if (b.left == 0 && escaping.isEmpty()) { overDelay += dt; if (overDelay > 0.25f) { over = 1; onWin() } }
        }
    }

    private fun onWin() {
        if (mode == 0) { level++; hints += 1 }
        else {
            if (lastDaily != today()) {
                streak = if (lastDaily == yesterday()) streak + 1 else 1
                lastDaily = today(); hints += 2
            }
        }
        save()
    }

    // ---------------- geometry ----------------
    private fun layout(pz: Puzzle) {
        val w = width.toFloat(); val h = height.toFloat()
        val top = 96f * d; val pad = 18f * d
        cell = min((w - 2 * pad) / pz.cols, (h - top - pad - 8f * d) / pz.rows)
        ox = (w - cell * pz.cols) / 2f
        oy = top + (h - top - pad - cell * pz.rows) / 2f
    }
    private fun cx(i: Int, cols: Int) = ox + (i % cols + 0.5f) * cell
    private fun cy(i: Int, cols: Int) = oy + (i / cols + 0.5f) * cell

    private fun bodyPoints(a: Arrow, cols: Int): MutableList<PointF> = a.cells.map { PointF(cx(it, cols), cy(it, cols)) }.toMutableList()

    private fun makeEsc(a: Arrow, pz: Puzzle): Esc {
        val pts = bodyPoints(a, pz.cols)
        val head = pts.last()
        val rayLen = pz.ray(a).size
        val body = a.cells.size
        val far = (rayLen + body + 2) * cell
        pts.add(PointF(head.x + DX[a.dir] * far, head.y + DY[a.dir] * far))
        val cum = FloatArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        val bodyLen = cum[pz.arrows[a.id].cells.size - 1]
        return Esc(a, pts, cum, bodyLen, cum.last())
    }

    private fun pointAt(pts: List<PointF>, cum: FloatArray, dist: Float): PointF {
        if (dist <= 0f) return pts.first()
        for (i in 1 until pts.size) if (dist <= cum[i]) {
            val t = (dist - cum[i - 1]) / max(0.0001f, cum[i] - cum[i - 1])
            return PointF(pts[i - 1].x + (pts[i].x - pts[i - 1].x) * t, pts[i - 1].y + (pts[i].y - pts[i - 1].y) * t)
        }
        return pts.last()
    }

    private fun subPath(pts: List<PointF>, cum: FloatArray, a: Float, b: Float): List<PointF> {
        val out = ArrayList<PointF>(); out.add(pointAt(pts, cum, a))
        for (i in 0 until pts.size) if (cum[i] > a && cum[i] < b) out.add(pts[i])
        out.add(pointAt(pts, cum, b)); return out
    }

    // ---------------- drawing ----------------
    private fun drawArrowLine(c: Canvas, pts: List<PointF>, color: Int, glow: Boolean = false) {
        if (pts.size < 2) return
        path.reset(); path.moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        if (glow) { p.strokeWidth = cell * 0.5f; p.color = Color.argb(120, 255, 193, 7); c.drawPath(path, p) }
        p.strokeWidth = cell * 0.22f; p.color = color; c.drawPath(path, p)
        // arrow head
        val a = pts[pts.size - 2]; val h = pts.last()
        var dx = h.x - a.x; var dy = h.y - a.y; val l = max(0.0001f, hypot(dx, dy)); dx /= l; dy /= l
        val tip = PointF(h.x + dx * cell * 0.38f, h.y + dy * cell * 0.38f)
        val bx = h.x - dx * cell * 0.04f; val by = h.y - dy * cell * 0.04f
        val nx = -dy; val ny = dx; val w = cell * 0.3f
        path.reset(); path.moveTo(tip.x, tip.y); path.lineTo(bx + nx * w, by + ny * w); path.lineTo(bx - nx * w, by - ny * w); path.close()
        p.style = Paint.Style.FILL; c.drawPath(path, p)
    }

    private fun drawGame(c: Canvas) {
        val pz = puzzle ?: return; val b = board ?: return
        layout(pz)
        val w = width.toFloat()
        // dots
        p.style = Paint.Style.FILL; p.color = DOT
        for (i in 0 until pz.cols * pz.rows) c.drawCircle(cx(i, pz.cols), cy(i, pz.cols), cell * 0.055f, p)
        // arrows
        for (a in pz.arrows) if (b.alive[a.id]) {
            val pts = bodyPoints(a, pz.cols)
            val sh = shake[a.id]
            if (sh != null) { val o = sin(sh * 70f) * cell * 0.09f * (sh / 0.4f); for (q in pts) q.x += o }
            val col = if (flash.containsKey(a.id)) Color.parseColor("#E53935") else PALETTE[a.id % PALETTE.size]
            drawArrowLine(c, pts, col, a.id == hintId)
        }
        for (e in escaping) drawArrowLine(c, subPath(e.pts, e.cum, e.s, e.s + e.bodyLen), PALETTE[e.a.id % PALETTE.size])
        // HUD
        label(c, if (mode == 0) "Level $level" else "Daily Challenge", w / 2f, 46f * d, 20f, INK, true)
        label(c, (0 until 3).joinToString(" ") { if (it < lives) "❤️" else "🤍" }, w / 2f, 74f * d, 16f, INK, false)
        btns.add(Btn(RectF(10f * d, 18f * d, 58f * d, 66f * d), "←", "", false) { screen = 0 })
        btns.add(Btn(RectF(w - 100f * d, 18f * d, w - 10f * d, 66f * d), "💡 $hints", "", false) { useHint() })
        for (bt in btns) drawBtn(c, bt)
        if (toastT > 0f) label(c, toast, w / 2f, oy - 8f * d, 15f, ACCENT, true)
        if (over != 0) drawOver(c)
    }

    private fun label(c: Canvas, t: String, x: Float, y: Float, sp: Float, color: Int, bold: Boolean, align: Paint.Align = Paint.Align.CENTER) {
        tp.textSize = sp * d; tp.color = color; tp.textAlign = align; tp.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        c.drawText(t, x, y, tp)
    }

    private fun drawBtn(c: Canvas, b: Btn) {
        p.style = Paint.Style.FILL; p.color = if (b.primary) ACCENT else PANEL
        c.drawRoundRect(b.r, 16f * d, 16f * d, p)
        val col = if (b.primary) Color.WHITE else INK
        if (b.sub.isEmpty()) label(c, b.title, b.r.centerX(), b.r.centerY() + 6f * d, 18f, col, true)
        else { label(c, b.title, b.r.centerX(), b.r.centerY() - 2f * d, 18f, col, true); label(c, b.sub, b.r.centerX(), b.r.centerY() + 18f * d, 12f, if (b.primary) Color.argb(220, 255, 255, 255) else SOFT, false) }
    }

    private fun drawMenu(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        // decorative arrows
        val demo = listOf(PointF(0.18f, 0.16f), PointF(0.34f, 0.16f), PointF(0.50f, 0.16f))
        cell = w * 0.12f
        drawArrowLine(c, listOf(PointF(w * 0.2f, h * 0.15f), PointF(w * 0.2f, h * 0.2f), PointF(w * 0.46f, h * 0.2f)), PALETTE[1])
        drawArrowLine(c, listOf(PointF(w * 0.8f, h * 0.12f), PointF(w * 0.62f, h * 0.12f), PointF(w * 0.62f, h * 0.19f)), PALETTE[2])
        label(c, "ARROW FLOW", w / 2f, h * 0.32f, 38f, INK, true)
        label(c, "Tap arrows to slide them out.", w / 2f, h * 0.32f + 34f * d, 15f, SOFT, false)
        label(c, "Clear the whole board.", w / 2f, h * 0.32f + 56f * d, 15f, SOFT, false)
        val bw = min(w - 48f * d, 340f * d); val l = (w - bw) / 2f
        btns.add(Btn(RectF(l, h * 0.50f, l + bw, h * 0.50f + 76f * d), "Play", "Level $level", true) { start(0) })
        val done = lastDaily == today()
        btns.add(Btn(RectF(l, h * 0.50f + 92f * d, l + bw, h * 0.50f + 168f * d), "Daily Challenge", if (done) "Completed today ✓" else "New puzzle every day", false) { start(1) })
        for (b in btns) drawBtn(c, b)
        label(c, "🔥 Streak $streak     💡 Hints $hints", w / 2f, h * 0.50f + 204f * d, 15f, INK, true)
        label(c, "No timer. Blocked taps cost a life. Use hints when stuck.", w / 2f, h - 36f * d, 12f, SOFT, false)
    }

    private fun drawOver(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.style = Paint.Style.FILL; p.color = Color.argb(150, 0, 0, 0); c.drawRect(0f, 0f, w, h, p)
        val pw = min(w - 40f * d, 340f * d); val l = (w - pw) / 2f; val t = h * 0.30f
        p.color = PANEL; c.drawRoundRect(RectF(l, t, l + pw, t + 300f * d), 24f * d, 24f * d, p)
        btns.clear()
        if (over == 1) {
            label(c, if (mode == 0) "Level ${level - 1} cleared!" else "Daily complete!", w / 2f, t + 50f * d, 22f, INK, true)
            label(c, (0 until 3).joinToString(" ") { if (it < lives) "⭐" else "☆" }, w / 2f, t + 100f * d, 30f, INK, false)
            if (mode == 1) label(c, "🔥 Streak $streak", w / 2f, t + 136f * d, 16f, SOFT, true)
            else label(c, "+1 hint earned", w / 2f, t + 136f * d, 16f, SOFT, true)
            if (mode == 0) btns.add(Btn(RectF(l + 24f * d, t + 160f * d, l + pw - 24f * d, t + 224f * d), "Next Level", "", true) { start(0) })
            btns.add(Btn(RectF(l + 24f * d, t + (if (mode == 0) 234f else 170f) * d, l + pw - 24f * d, t + (if (mode == 0) 286f else 234f) * d), "Menu", "", false) { screen = 0 })
        } else {
            label(c, "Out of lives", w / 2f, t + 56f * d, 22f, INK, true)
            label(c, "Try again, you can do it!", w / 2f, t + 96f * d, 15f, SOFT, false)
            btns.add(Btn(RectF(l + 24f * d, t + 130f * d, l + pw - 24f * d, t + 194f * d), "Retry", "", true) { start(mode) })
            btns.add(Btn(RectF(l + 24f * d, t + 208f * d, l + pw - 24f * d, t + 270f * d), "Menu", "", false) { screen = 0 })
        }
        for (b in btns) drawBtn(c, b)
    }

    // ---------------- actions ----------------
    private fun useHint() {
        val b = board ?: return
        if (over != 0 || lives <= 0) return
        if (hints <= 0) { msg("No hints left. Clear levels to earn more."); return }
        val free = b.freeArrows()
        if (free.isEmpty()) return
        hintId = free[(Math.random() * free.size).toInt()].id; hintT = 2.5f
        hints--; save()
    }

    private fun tapBoard(x: Float, y: Float) {
        val pz = puzzle ?: return; val b = board ?: return
        if (over != 0 || lives <= 0) return
        var best: Arrow? = null; var bd = cell * 0.55f
        for (a in pz.arrows) {
            if (!b.alive[a.id]) continue
            var dmin = Float.MAX_VALUE
            for (i in 0 until a.cells.size) {
                val px = cx(a.cells[i], pz.cols); val py = cy(a.cells[i], pz.cols)
                dmin = min(dmin, hypot(x - px, y - py))
                if (i > 0) dmin = min(dmin, distToSeg(x, y, cx(a.cells[i - 1], pz.cols), cy(a.cells[i - 1], pz.cols), px, py))
            }
            if (dmin < bd) { bd = dmin; best = a }
        }
        val a = best ?: return          // taps on empty space are ignored (no penalty)
        val blk = b.blocker(a)
        if (blk == -1) {
            escaping.add(makeEsc(a, pz)); b.remove(a)
            if (a.id == hintId) hintId = -1
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        } else {
            lives--; shake[a.id] = 0.4f; flash[blk] = 0.8f
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private fun distToSeg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val vx = bx - ax; val vy = by - ay; val l2 = vx * vx + vy * vy
        val t = if (l2 == 0f) 0f else (((px - ax) * vx + (py - ay) * vy) / l2).coerceIn(0f, 1f)
        return hypot(px - (ax + vx * t), py - (ay + vy * t))
    }

    // ---------------- touch ----------------
    private var dx0 = 0f; private var dy0 = 0f; private var moved = false
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dx0 = ev.x; dy0 = ev.y; moved = false }
            MotionEvent.ACTION_MOVE -> if (hypot(ev.x - dx0, ev.y - dy0) > 14f * d) moved = true
            MotionEvent.ACTION_UP -> if (!moved) {
                val bt = btns.firstOrNull { it.r.contains(ev.x, ev.y) }
                if (bt != null) bt.onClick() else if (screen == 1) tapBoard(ev.x, ev.y)
            }
        }
        return true
    }
}
