package com.venice.bbauto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot

class HintView(ctx: Context) : View(ctx) {
    @Volatile var plan: List<Solver.Move> = emptyList()
    @Volatile var board: RectF? = null
    @Volatile var tray: RectF? = null
    @Volatile var offX = 0f
    @Volatile var offY = 1f
    // [offsetX, offsetY (sel, piece relatif ke jari saat jari di titik tekan), gainX, gainY]
    @Volatile var model: FloatArray? = null

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = 4f
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 38f
        color = Color.WHITE
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        setShadowLayer(5f, 0f, 0f, Color.BLACK)
    }
    private val colors = intArrayOf(Color.GREEN, Color.YELLOW, Color.CYAN)

    override fun onDraw(c: Canvas) {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        c.translate(-loc[0].toFloat(), -loc[1].toFloat())
        val b = board ?: return
        stroke.color = Color.argb(170, 255, 255, 255)
        stroke.strokeWidth = 3f
        c.drawRect(b, stroke)
        val t = tray
        if (t != null) c.drawRect(t, stroke)
        val cs = b.width() / Solver.W
        val slotW = (t?.width() ?: 0f) / 3f
        plan.forEachIndexed { i, m ->
            stroke.color = colors[i % 3]
            stroke.strokeWidth = 6f
            for (cell in m.piece.cells) {
                val l = b.left + (m.x + cell[0]) * cs
                val tp = b.top + (m.y + cell[1]) * cs
                c.drawRect(l + 8, tp + 8, l + cs - 8, tp + cs - 8, stroke)
            }
            val f = m.piece.cells[0]
            c.drawText("${i + 1}", b.left + (m.x + f[0]) * cs + 30, b.top + (m.y + f[1]) * cs + 42, txt)
            if (t != null) c.drawText("${i + 1}", t.left + m.piece.slot * slotW + slotW / 2f, t.top - 12f, txt)
            // lingkaran putih = tempat JARI harus berada (piece melayang di atas jari)
            val mc = Held.centroidCells(m.piece)
            val tx = b.left + (m.x + mc[0]) * cs
            val ty = b.top + (m.y + mc[1]) * cs
            val md = model
            val fx: Float
            val fy: Float
            if (md != null) {
                val f0x = m.piece.cx
                val f0y = m.piece.cy - 20f
                fx = f0x + (tx - (f0x + md[0] * cs)) / md[2]
                fy = f0y + (ty - (f0y + md[1] * cs)) / md[3]
            } else {
                fx = tx + offX * cs
                fy = ty + offY * cs
            }
            c.drawCircle(fx, fy, cs * 0.22f, ring)
            c.drawText("${i + 1}", fx, fy + 13f, txt)
        }
    }
}

class AutoService : AccessibilityService() {

    companion object {
        @Volatile var instance: AutoService? = null
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    @Volatile private var hint: HintView? = null
    private var panel: View? = null

    @Volatile private var running = false
    @Volatile private var auto = false
    @Volatile private var thr = 0.45f
    @Volatile private var lift = 1.0f
    @Volatile private var rects: Pair<RectF, RectF>? = null

    @Volatile private var learned = false
    @Volatile private var learnX = 0f
    @Volatile private var learnY = 0f
    @Volatile private var gainX = 1.5f
    @Volatile private var gainY = 1.5f
    @Volatile private var gainKnown = false
    private val offCache = HashMap<String, FloatArray>()

    private var worker: Thread? = null
    private var lastW = 0
    private var lastSig = ""
    private var planSig = ""
    private var plan: List<Solver.Move>? = null
    private var stable = 0
    private var idle = 0
    private var rescueIdx = 0
    private var fails = 0
    private var lastPlaced = ""
    private var autoChipView: TextView? = null

    // titik tap (fraksi layar) buat tutup iklan / restart. Sesuaikan kalau meleset.
    private val rescuePts = arrayOf(
        floatArrayOf(0.50f, 0.62f),
        floatArrayOf(0.50f, 0.72f),
        floatArrayOf(0.92f, 0.06f),
        floatArrayOf(0.50f, 0.55f)
    )

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        buildHint()
        buildPanel()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        stopWork()
        try { hint?.let { wm.removeView(it) } } catch (_: Throwable) {}
        try { panel?.let { wm.removeView(it) } } catch (_: Throwable) {}
        instance = null
        super.onDestroy()
    }

    private fun toast(t: String) { ui.post { Toast.makeText(this, t, Toast.LENGTH_SHORT).show() } }

    private fun nap(ms: Long) { try { Thread.sleep(ms) } catch (_: InterruptedException) {} }

    private fun chip(t: String): TextView = TextView(this).apply {
        text = t
        setTextColor(Color.WHITE)
        textSize = 11f
        setPadding(14, 10, 14, 10)
        setSingleLine(true)
        setBackgroundColor(Color.argb(210, 15, 15, 40))
    }

    private fun buildHint() {
        val hv = HintView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(hv, lp)
        hint = hv
    }

    private fun buildPanel() {
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = 120 }

        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val handle = chip("BB")
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val mx = e.rawX - dx
                    val my = e.rawY - dy
                    if (abs(mx) > 12 || abs(my) > 12) moved = true
                    if (moved) { lp.x = sx + mx.toInt(); lp.y = sy + my.toInt(); wm.updateViewLayout(root, lp) }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                }
            }
            true
        }

        val startChip = chip("Mulai")
        startChip.setOnClickListener {
            if (running) { stopWork(); startChip.text = "Mulai" }
            else { startWork(); if (running) startChip.text = "Stop" }
        }
        val autoChip = chip("Auto:OFF")
        autoChipView = autoChip
        autoChip.setOnClickListener { auto = !auto; autoChip.text = if (auto) "Auto:ON" else "Auto:OFF" }
        val detChip = chip("Deteksi")
        detChip.setOnClickListener { rects = null; toast("Deteksi ulang saat tick berikutnya") }
        val liftChip = chip("Lift " + "%.2f".format(lift))
        liftChip.setOnClickListener {
            lift += 0.25f
            if (lift > 3f) lift = 0f
            learned = false
            gainKnown = false
            offCache.clear()
            gainX = 1.5f
            gainY = 1.5f
            hint?.model = null
            hint?.offX = 0f
            hint?.offY = lift
            hint?.invalidate()
            liftChip.text = "Lift " + "%.2f".format(lift)
            toast("Kalibrasi direset")
        }
        val sensChip = chip("Sens " + "%.2f".format(thr))
        sensChip.setOnClickListener {
            thr += 0.05f
            if (thr > 0.71f) thr = 0.30f
            sensChip.text = "Sens " + "%.2f".format(thr)
        }

        body.addView(startChip); body.addView(autoChip); body.addView(detChip)
        body.addView(liftChip); body.addView(sensChip)
        root.addView(handle); root.addView(body)
        wm.addView(root, lp)
        panel = root
    }

    private fun startWork() {
        if (running) return
        if (!CaptureService.ready) { toast("Izin tangkap layar belum aktif (buka app BB Auto)"); return }
        lastSig = ""; planSig = ""; plan = null; stable = 0; idle = 0; rescueIdx = 0; fails = 0; lastPlaced = ""
        running = true
        worker = Thread {
            while (running) {
                var wait = 500L
                try { wait = tick() } catch (_: Throwable) {}
                nap(wait)
            }
            ui.post { hint?.plan = emptyList(); hint?.invalidate() }
        }.also { it.start() }
    }

    private fun stopWork() {
        running = false
        worker?.interrupt()
    }

    private fun clearHint() {
        if (hint?.plan?.isNotEmpty() == true) ui.post { hint?.plan = emptyList(); hint?.invalidate() }
    }

    private fun tick(): Long {
        val bmp = CaptureService.frame() ?: return 300
        var cur = rects
        if (cur == null || bmp.width != lastW) {
            val found = Vision.detect(bmp)
            rects = found
            cur = found
            lastW = bmp.width
            lastSig = ""; planSig = ""
            ui.post { hint?.board = found?.first; hint?.tray = found?.second; hint?.invalidate() }
            if (found == null) { toast("Papan tidak terdeteksi. Buka game lalu tekan Deteksi"); return 1500 }
        }
        val (board, tray) = cur ?: return 800

        val cells = Vision.readBoard(bmp, board, thr)
        val pieces = Vision.readPieces(bmp, tray, thr)

        if (pieces.isEmpty()) {
            idle++
            lastSig = ""
            if (auto && idle >= 8 && idle % 4 == 0) rescue(bmp)
            clearHint()
            return 600
        }
        idle = 0

        val sig = cells.joinToString("") { if (it >= 0) "1" else "0" } + "|" +
                pieces.joinToString(";") { p -> p.slot.toString() + ":" + p.cells.joinToString(",") { c -> "" + c[0] + c[1] } }
        if (sig != lastSig) {
            lastSig = sig
            stable = 0
            clearHint()
            return 200
        }
        stable++
        if (stable < 3) return 200

        if (sig != planSig) {
            planSig = sig
            val solved = Solver.solve(cells, pieces)
            plan = solved
            val ox = if (learned) -learnX else 0f
            val oy = if (learned) -learnY else lift
            ui.post {
                hint?.plan = solved ?: emptyList()
                hint?.offX = ox
                hint?.offY = oy
                hint?.invalidate()
            }
        }
        val sol = plan
        if (sol == null || sol.isEmpty()) {
            if (auto && stable >= 4 && stable % 4 == 0) rescue(bmp)
            return 600
        }

        if (auto) {
            if (sig == lastPlaced) fails++ else fails = 0
            lastPlaced = sig
            if (fails >= 3) {
                auto = false
                ui.post { autoChipView?.text = "Auto:OFF" }
                toast("Auto berhenti: drop gagal 3x. Kirim teks toast terakhir ke Claude")
                return 1000
            }
            val ok = place(sol.first(), board)
            lastSig = ""; planSig = ""; stable = 0
            return if (ok) 350 else 900
        }
        return 500
    }

    /**
     * Model: posisi_piece = U + off + gain * (jari - U), U = titik angkat. Offset di-cache per bentuk piece,
     * gain diukur sekali. Setelah drag, posisi piece diverifikasi/dikoreksi sebelum jari dilepas.
     */
    private fun place(m: Solver.Move, board: RectF): Boolean {
        ui.post { hint?.plan = emptyList(); hint?.invalidate() }
        nap(200)
        val ref = CaptureService.frame() ?: return false
        val sw = ref.width.toFloat()
        val sh = ref.height.toFloat()
        val cs = board.width() / Solver.W
        val mg = 70f
        val c = Held.centroidCells(m.piece)
        val tx = board.left + (m.x + c[0]) * cs
        val ty = board.top + (m.y + c[1]) * cs
        val ux = m.piece.cx
        val uy = m.piece.cy - 20f
        val key = "" + m.piece.w + "x" + m.piece.h + ":" + m.piece.cells.size

        val down = Path()
        down.moveTo(m.piece.cx, m.piece.cy)
        down.lineTo(ux, uy)
        var stroke = GestureDescription.StrokeDescription(down, 0, 220, true)
        if (!send(stroke)) return false

        var fx = ux
        var fy = uy
        var gx = gainX
        var gy = gainY

        fun go(nx: Float, ny: Float, dur: Long): Boolean {
            val p = Path()
            p.moveTo(fx, fy)
            p.lineTo(nx, ny)
            val ns = stroke.continueStroke(p, 0, dur, true)
            if (!send(ns)) return false
            stroke = ns
            fx = nx
            fy = ny
            return true
        }

        fun abort(msg: String): Boolean {
            val back = Path()
            back.moveTo(fx, fy)
            back.lineTo(ux, sh - mg)
            send(stroke.continueStroke(back, 0, 500, false))
            toast(msg)
            return false
        }

        fun probe(ex: Float, ey: Float): FloatArray? {
            nap(380)
            val fr = CaptureService.frame() ?: return null
            return Held.locate(ref, fr, m.piece, cs, ex, ey, 0.5f)
        }

        var off = offCache[key]
        if (off == null) {
            // kalibrasi sekali per bentuk piece, di zona kosong bawah layar
            nap(300)
            val pgx = ux + (if (learned) learnX * cs else 0f)
            val pgy = uy + (if (learned) learnY * cs else -lift * cs)
            val f1y = (uy + 1.5f * cs).coerceAtMost(sh - mg)
            if (!go(ux, f1y, 380)) return false
            val p1 = probe(pgx + gx * (fx - ux), pgy + gy * (fy - uy))
                ?: return abort("Kalibrasi gagal: piece tidak terdeteksi (p1)")
            var plx = p1[0]
            var ply = p1[1]
            if (!gainKnown) {
                val f2y = (fy + 3f * cs).coerceAtMost(sh - mg)
                if (f2y - fy > cs) {
                    val by = fy
                    if (!go(fx, f2y, 400)) return false
                    val p2 = probe(plx, ply + gy * (f2y - by)) ?: return abort("Kalibrasi gagal (p2)")
                    val g = (p2[1] - ply) / (f2y - by)
                    if (g in 0.8f..2.5f) gy = g
                    plx = p2[0]
                    ply = p2[1]
                }
                val dir = if (tx >= fx) 1f else -1f
                var f3x = (fx + dir * 3.5f * cs).coerceIn(mg, sw - mg)
                if (abs(f3x - fx) < cs) f3x = (fx - dir * 3.5f * cs).coerceIn(mg, sw - mg)
                if (abs(f3x - fx) > cs) {
                    val bx = fx
                    if (!go(f3x, fy, 400)) return false
                    val p3 = probe(plx + gx * (f3x - bx), ply) ?: return abort("Kalibrasi gagal (p3)")
                    val g = (p3[0] - plx) / (f3x - bx)
                    if (g in 0.8f..2.5f) gx = g
                    plx = p3[0]
                    ply = p3[1]
                }
                gainX = gx
                gainY = gy
                gainKnown = true
            }
            val ox = (plx - gx * (fx - ux) - ux) / cs
            val oy = (ply - gy * (fy - uy) - uy) / cs
            off = floatArrayOf(ox, oy)
            offCache[key] = off
            learnX = ox
            learnY = oy
            learned = true
        } else {
            nap(120)
        }

        val o = off ?: return abort("Offset kosong")
        val tfx = ux + (tx - ux - o[0] * cs) / gx
        val tfy = uy + (ty - uy - o[1] * cs) / gy
        if (tfx < 4f || tfx > sw - 4f || tfy < 4f || tfy > sh - 4f) return abort("Target di luar jangkauan jari")
        val dist = hypot(tfx - fx, tfy - fy)
        if (!go(tfx, tfy, (250 + dist * 0.35f).toLong().coerceIn(300L, 1200L))) return false
        nap(300)

        // verifikasi posisi piece yang terlihat, koreksi kalau perlu
        var ver = false
        var err = -1f
        for (iter in 0..2) {
            val fr = CaptureService.frame() ?: break
            val loc = Held.locate(ref, fr, m.piece, cs, tx, ty, 0.45f) ?: break
            val ex = tx - loc[0]
            val ey = ty - loc[1]
            val e = hypot(ex, ey)
            if (e > cs * 1.5f) break
            ver = true
            err = e
            if (err < cs * 0.12f || iter == 2) break
            val nx = (fx + ex / gx).coerceIn(4f, sh.coerceAtLeast(sw) - 4f).coerceAtMost(sw - 4f)
            val ny = (fy + ey / gy).coerceIn(4f, sh - 4f)
            if (!go(nx, ny, 160)) return false
            nap(260)
        }

        if (ver && err > cs * 0.25f) return abort("Dibatalkan: meleset " + err.toInt() + "px")

        if (ver) {
            // perbarui cache dari posisi akhir yang terverifikasi
            val no = floatArrayOf((tx - ux - gx * (fx - ux)) / cs, (ty - uy - gy * (fy - uy)) / cs)
            offCache[key] = no
            learnX = no[0]
            learnY = no[1]
        }

        val hold = Path()
        hold.moveTo(fx, fy)
        send(stroke.continueStroke(hold, 0, 250, false))

        val md = floatArrayOf(learnX, learnY, gx, gy)
        ui.post { hint?.model = md; hint?.invalidate() }
        toast(
            "g " + "%.2f".format(gx) + "/" + "%.2f".format(gy) +
                    " off " + "%.2f".format(learnX) + "/" + "%.2f".format(learnY) +
                    " ver=" + (if (ver) err.toInt().toString() + "px" else "X")
        )
        return true
    }

    private fun send(s: GestureDescription.StrokeDescription): Boolean {
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        val cb = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { ok.set(true); latch.countDown() }
            override fun onCancelled(g: GestureDescription?) { latch.countDown() }
        }
        val g = GestureDescription.Builder().addStroke(s).build()
        if (!dispatchGesture(g, cb, ui)) return false
        try { latch.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) { return false }
        return ok.get()
    }

    private fun rescue(bmp: Bitmap) {
        val p = rescuePts[rescueIdx++ % rescuePts.size]
        val path = Path()
        path.moveTo(p[0] * bmp.width, p[1] * bmp.height)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(g, null, null)
    }
}
