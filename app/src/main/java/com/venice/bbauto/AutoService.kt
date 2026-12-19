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

    /** Tekan piece, angkat, ukur posisi piece di layar, hitung gain drag (gerak piece vs jari), koreksi sampai pas, baru lepas. */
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

        val down = Path()
        down.moveTo(m.piece.cx, m.piece.cy)
        down.lineTo(ux, uy)
        var stroke = GestureDescription.StrokeDescription(down, 0, 300, true)
        if (!send(stroke)) return
        nap(450)

        // posisi piece setelah terangkat (jari ada di ux,uy)
        var px = ux + (if (learned) learnX * cs else 0f)
        var py = uy + (if (learned) learnY * cs else -lift * cs)
        var measured = false
        val now0 = CaptureService.frame()
        if (now0 != null) {
            val loc = Held.locate(ref, now0, m.piece, cs, px, py)
            if (loc != null && abs(loc[0] - ux) < cs * 6 && abs(loc[1] - uy) < cs * 6) {
                px = loc[0]
                py = loc[1]
                measured = true
                learnX = (px - ux) / cs
                learnY = (py - uy) / cs
                learned = true
            }
        }

        var gx = gainX
        var gy = gainY
        var fx = ux
        var fy = uy
        var iter = 0
        while (iter < 5) {
            val dx = tx - px
            val dy = ty - py
            if (measured && Math.hypot(dx.toDouble(), dy.toDouble()) < cs * 0.10) break
            val nx = (fx + dx / gx).coerceIn(2f, sw - 2f)
            val ny = (fy + dy / gy).coerceIn(2f, sh - 2f)
            val ddx = nx - fx
            val ddy = ny - fy
            val dist = Math.hypot(ddx.toDouble(), ddy.toDouble()).toFloat()
            val p = Path()
            p.moveTo(fx, fy)
            if (iter == 0) p.lineTo((fx + nx) / 2f, (fy + ny) / 2f)
            p.lineTo(nx, ny)
            stroke = stroke.continueStroke(p, 0, (250 + dist * 0.5f).toLong().coerceAtMost(800L), true)
            if (!send(stroke)) return
            nap(450)
            val prx = px
            val pry = py
            fx = nx
            fy = ny
            val now = CaptureService.frame()
            val loc = if (now != null) Held.locate(ref, now, m.piece, cs, prx + ddx * gx, pry + ddy * gy) else null
            if (loc == null) {
                px = prx + ddx * gx
                py = pry + ddy * gy
                measured = false
                break
            }
            if (abs(ddx) > cs * 0.4f) { val g = (loc[0] - prx) / ddx; if (g in 0.4f..4f) gx = g }
            if (abs(ddy) > cs * 0.4f) { val g = (loc[1] - pry) / ddy; if (g in 0.4f..4f) gy = g }
            px = loc[0]
            py = loc[1]
            measured = true
            iter++
        }

        val err = Math.hypot((tx - px).toDouble(), (ty - py).toDouble()).toFloat()
        if (measured && err > cs * 0.30f) {
            // belum pas: batalkan (balik ke tray) daripada jatuh di tempat salah
            val back = Path()
            back.moveTo(fx, fy)
            back.lineTo(m.piece.cx, m.piece.cy + 60f)
            send(stroke.continueStroke(back, 0, 500, false))
            toast("Piece belum pas (" + err.toInt() + "px), dibatalkan")
            return
        }
        gainX = gx
        gainY = gy
        if (learned) {
            val md = floatArrayOf(learnX, learnY, gx, gy)
            ui.post { hint?.model = md; hint?.invalidate() }
        }
        toast("gain " + "%.2f".format(gx) + "/" + "%.2f".format(gy) + "  err " + err.toInt() + "px")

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
