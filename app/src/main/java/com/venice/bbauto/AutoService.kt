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

class HintView(ctx: Context) : View(ctx) {
    @Volatile var plan: List<Solver.Move> = emptyList()
    @Volatile var board: RectF? = null
    @Volatile var tray: RectF? = null
    // posisi jari relatif ke titik target piece, satuan sel
    @Volatile var offX = 0f
    @Volatile var offY = 1f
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

    // offset piece relatif ke jari (satuan sel), diukur otomatis dari layar
    @Volatile private var learned = false
    @Volatile private var learnX = 0f
    @Volatile private var learnY = 0f
    @Volatile private var gainX = 1f
    @Volatile private var gainY = 1f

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
            gainX = 1f
            gainY = 1f
            hint?.model = null
            hint?.offX = 0f
            hint?.offY = lift
            hint?.invalidate()
            liftChip.text = "Lift " + "%.2f".format(lift)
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
            return 350
        }
        stable++
        if (stable < 2) return 300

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
                toast("Auto berhenti: drop gagal 3x. Cek Deteksi / Sens")
                return 1000
            }
            place(sol.first(), board)
            lastSig = ""; planSig = ""; stable = 0
            return 700
        }
        return 500
    }

    /** Kalibrasi 2 titik di area bersih (bawah papan) -> offset & gain, drag ke target, verifikasi kalau bisa, baru lepas. */
    private fun place(m: Solver.Move, board: RectF) {
        nap(250)
        val ref = CaptureService.frame() ?: return
        val sw = ref.width.toFloat()
        val sh = ref.height.toFloat()
        val cs = board.width() / Solver.W
        val c = Held.centroidCells(m.piece)
        val tx = board.left + (m.x + c[0]) * cs
        val ty = board.top + (m.y + c[1]) * cs
        val ux = m.piece.cx
        val uy = m.piece.cy - 20f

        // 1) tekan + angkat sedikit
        val down = Path()
        down.moveTo(m.piece.cx, m.piece.cy)
        down.lineTo(ux, uy)
        var stroke = GestureDescription.StrokeDescription(down, 0, 300, true)
        if (!send(stroke)) return
        nap(450)

        // probe 1: posisi piece setelah terangkat
        var p1x = ux + (if (learned) learnX * cs else 0f)
        var p1y = uy + (if (learned) learnY * cs else -lift * cs)
        var ok1 = false
        val fr1 = CaptureService.frame()
        if (fr1 != null) {
            val l1 = Held.locate(ref, fr1, m.piece, cs, p1x, p1y)
            if (l1 != null) { p1x = l1[0]; p1y = l1[1]; ok1 = true }
        }

        // probe 2: geser jari ke bawah-samping (masih area bersih), ukur lagi -> gain
        val dirX = if (tx >= ux) 1f else -1f
        val f2x = (ux + dirX * cs * 1.5f).coerceIn(2f, sw - 2f)
        val f2y = (uy + cs * 2f).coerceIn(2f, sh - 2f)
        val pr = Path()
        pr.moveTo(ux, uy)
        pr.lineTo(f2x, f2y)
        stroke = stroke.continueStroke(pr, 0, 450, true)
        if (!send(stroke)) return
        nap(450)

        var gx = gainX
        var gy = gainY
        val dfx = f2x - ux
        val dfy = f2y - uy
        var p2x = p1x + dfx * gx
        var p2y = p1y + dfy * gy
        var ok2 = false
        val fr2 = CaptureService.frame()
        if (fr2 != null) {
            val l2 = Held.locate(ref, fr2, m.piece, cs, p2x, p2y)
            if (l2 != null) {
                p2x = l2[0]; p2y = l2[1]; ok2 = true
                if (ok1) {
                    if (abs(dfx) > cs * 0.5f) { val g = (p2x - p1x) / dfx; if (g in 0.5f..3f) gx = g }
                    if (abs(dfy) > cs * 0.5f) { val g = (p2y - p1y) / dfy; if (g in 0.5f..3f) gy = g }
                }
            }
        }

        // 2) drag ke target memakai model
        var fx = (f2x + (tx - p2x) / gx).coerceIn(2f, sw - 2f)
        var fy = (f2y + (ty - p2y) / gy).coerceIn(2f, sh - 2f)
        val mv = Path()
        mv.moveTo(f2x, f2y)
        mv.lineTo(fx, fy)
        val dist = Math.hypot((fx - f2x).toDouble(), (fy - f2y).toDouble()).toFloat()
        stroke = stroke.continueStroke(mv, 0, (400 + dist * 0.6f).toLong().coerceAtMost(1500L), true)
        if (!send(stroke)) return
        nap(500)

        // 3) verifikasi + koreksi (kalau piece terukur di target)
        var ver = false
        var err = -1f
        for (iter in 0..3) {
            val fr = CaptureService.frame() ?: break
            val loc = Held.locate(ref, fr, m.piece, cs, tx, ty) ?: break
            ver = true
            val ex = tx - loc[0]
            val ey = ty - loc[1]
            err = Math.hypot(ex.toDouble(), ey.toDouble()).toFloat()
            if (err < cs * 0.10f || iter == 3) break
            val nx = (fx + ex / gx).coerceIn(2f, sw - 2f)
            val ny = (fy + ey / gy).coerceIn(2f, sh - 2f)
            val cp = Path()
            cp.moveTo(fx, fy)
            cp.lineTo(nx, ny)
            stroke = stroke.continueStroke(cp, 0, 250, true)
            if (!send(stroke)) return
            fx = nx
            fy = ny
            nap(450)
        }

        if (ok1) {
            learnX = (p1x - ux) / cs
            learnY = (p1y - uy) / cs
            learned = true
        }
        if (ok1 && ok2) { gainX = gx; gainY = gy }
        if (learned) {
            val md = floatArrayOf(learnX, learnY, gx, gy)
            ui.post { hint?.model = md; hint?.invalidate() }
        }
        val info = "g " + "%.2f".format(gx) + "/" + "%.2f".format(gy) +
                " p1=" + (if (ok1) "ok" else "X") + " p2=" + (if (ok2) "ok" else "X") +
                " ver=" + (if (ver) err.toInt().toString() + "px" else "X")

        if (ver && err > cs * 0.30f) {
            val back = Path()
            back.moveTo(fx, fy)
            back.lineTo(m.piece.cx, m.piece.cy + 60f)
            send(stroke.continueStroke(back, 0, 500, false))
            toast("Dibatalkan, belum pas. " + info)
            return
        }
        toast(info)
        val hold = Path()
        hold.moveTo(fx, fy)
        send(stroke.continueStroke(hold, 0, 400, false))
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
