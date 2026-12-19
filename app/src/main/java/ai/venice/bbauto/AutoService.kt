package ai.venice.bbauto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class AutoService : AccessibilityService() {

    private lateinit var wm: WindowManager
    private lateinit var panelLp: WindowManager.LayoutParams
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private val ui = Handler(Looper.getMainLooper())

    private var panel: LinearLayout? = null
    private var bubble: TextView? = null
    private var status: TextView? = null
    private var btnAuto: Button? = null

    private var bx = 0
    private var by = 0
    private var cell = 0
    private var scale = 55
    private var off = 0
    private val slots = arrayOf(intArrayOf(0, 0), intArrayOf(0, 0), intArrayOf(0, 0))
    private var ref = 0
    private var minimized = false
    private var isExpanded = true

    @Volatile private var running = false
    @Volatile private var busy = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        load()
        if (panel == null) buildMenu()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false
        try { panel?.let { wm.removeView(it) } } catch (e: Exception) {}
        try { bubble?.let { wm.removeView(it) } } catch (e: Exception) {}
        panel = null
        bubble = null
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun prefs() = getSharedPreferences("bb", MODE_PRIVATE)
    private fun load() {
        val p = prefs()
        bx = p.getInt("bx", 0); by = p.getInt("by", 0); cell = p.getInt("cell", 0)
        scale = p.getInt("scale", 55); off = p.getInt("off", 0)
        for (i in 0..2) { slots[i][0] = p.getInt("sx$i", 0); slots[i][1] = p.getInt("sy$i", 0) }
    }
    private fun save() {
        prefs().edit()
            .putInt("bx", bx).putInt("by", by).putInt("cell", cell)
            .putInt("scale", scale).putInt("off", off)
            .putInt("sx0", slots[0][0]).putInt("sy0", slots[0][1])
            .putInt("sx1", slots[1][0]).putInt("sy1", slots[1][1])
            .putInt("sx2", slots[2][0]).putInt("sy2", slots[2][1])
            .apply()
    }

    private fun say(s: String) { ui.post { status?.text = s } }
    private fun refreshUi() { ui.post { btnAuto?.text = if (running) "STOP" else "AUTO"; bubble?.text = if (running) "STOP" else "BB" } }

    private fun lp(w: Int, h: Int, x: Int, y: Int): WindowManager.LayoutParams {
        val p = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START; p.x = x; p.y = y
        return p
    }

    private fun btn(t: String, f: () -> Unit): Button {
        val b = Button(this).apply { text = t; textSize = 11f; setAllCaps(false); setPadding(dp(8), dp(6), dp(8), dp(6)); setOnClickListener { f() } }
        return b
    }

    private fun row(a: Button, b: Button): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r.addView(a, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return r
    }

    private fun makeDraggable(handle: View, target: View, p: WindowManager.LayoutParams, onTap: (() -> Unit)?) {
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = p.x; sy = p.y; tx = e.rawX; ty = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    if (moved) { p.x = sx + dx; p.y = sy + dy; try { wm.updateViewLayout(target, p) } catch (ex: Exception) {} }
                }
                MotionEvent.ACTION_UP -> { if (!moved) onTap?.invoke() }
            }
            true
        }
    }

    private fun buildMenu() {
        val wrap = WindowManager.LayoutParams.WRAP_CONTENT
        panelLp = lp(wrap, wrap, dp(12), dp(90))
        bubbleLp = lp(dp(48), dp(48), dp(12), dp(90))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#EE0B1220")); setPadding(dp(8), dp(4), dp(8), dp(8)); setMinimumWidth(dp(200)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(this).apply { text = "= BB AUTOPLAY"; setTextColor(Color.parseColor("#3FD0FF")); textSize = 12f; setPadding(0, dp(8), dp(8), dp(8)) }
        val minBtn = TextView(this).apply { text = "_"; setTextColor(Color.WHITE); textSize = 22f; setPadding(dp(14), 0, dp(6), 0); setOnClickListener { setMin(true) } }
        head.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)); head.addView(minBtn)
        box.addView(head)
        status = TextView(this).apply { text = if (cell > 0) "siap ($cell px)" else "kalibrasi"; setTextColor(Color.parseColor("#8FA0C0")); textSize = 11f; typeface = Typeface.MONOSPACE }
        box.addView(status)
        btnAuto = btn("AUTO") { toggle() }
        box.addView(btnAuto)
        box.addView(btn("Kalibrasi papan") { calBoard() })
        box.addView(btn("Kalibrasi blok") { calSlots() })
        box.addView(row(btn("Tes baca") { Thread { safeCycle(false, false) }.start() }, btn("1 langkah") { Thread { safeCycle(true, false) }.start() }))
        box.addView(row(btn("Skala -") { scale = max(30, scale - 5); save(); say("skala $scale%") }, btn("Skala +") { scale = min(90, scale + 5); save(); say("skala $scale%") }))
        box.addView(row(btn("Ofs -") { off = max(-16, off - 1); save(); say("ofs ${off * 25}%") }, btn("Ofs +") { off = min(16, off + 1); save(); say("ofs ${off * 25}%") }))
        makeDraggable(head, box, panelLp, null)
        panel = box; wm.addView(box, panelLp)
        val bb = TextView(this).apply { text = "BB"; gravity = Gravity.CENTER; textSize = 12f; setTextColor(Color.WHITE); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#EE1B6EF0")); setStroke(dp(2), Color.WHITE) }; visibility = View.GONE }
        makeDraggable(bb, bb, bubbleLp) { if (running) stopAuto() else setMin(false) }
        bubble = bb; wm.addView(bb, bubbleLp)
    }

    private fun setMin(m: Boolean) {
        val p = panel ?: return; val b = bubble ?: return
        minimized = m
        try { if (m) { bubbleLp.x = panelLp.x; bubbleLp.y = panelLp.y; wm.updateViewLayout(b, bubbleLp) } else { panelLp.x = bubbleLp.x; panelLp.y = bubbleLp.y; wm.updateViewLayout(p, panelLp) } } catch (e: Exception) {}
        applyVis(false)
    }

    private fun applyVis(hidden: Boolean) {
        panel?.visibility = if (minimized) View.GONE else if (hidden) View.INVISIBLE else View.VISIBLE
        bubble?.visibility = if (!minimized) View.GONE else if (hidden) View.INVISIBLE else View.VISIBLE
    }

    private fun capturePoints(prompts: List<String>, done: (List<IntArray>) -> Unit) {
        val pts = ArrayList<IntArray>(); val v = TextView(this).apply { text = prompts[0]; setBackgroundColor(Color.parseColor("#66000000")); setPadding(dp(16), dp(70), dp(16), 0) }
        wm.addView(v, lp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, 0, 0))
        v.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_DOWN) { pts.add(intArrayOf(e.rawX.toInt(), e.rawY.toInt())); if (pts.size >= prompts.size) { try { wm.removeView(v) } catch (ex: Exception) {}; done(pts) } else v.text = prompts[pts.size] }; true }
    }

    private fun calBoard() { capturePoints(listOf("Tap kiri-atas", "Tap kanan-bawah")) { p -> bx = p[0][0]; by = p[0][1]; cell = (((p[1][0] - p[0][0]) + (p[1][1] - p[0][1])) / 14f).roundToInt(); if (cell < 20) { cell = 0; say("gagal") } else { save(); say("ok: $cell px") } } }
    private fun calSlots() { capturePoints(listOf("Tap blok 1", "Tap blok 2", "Tap blok 3")) { p -> for (i in 0..2) { slots[i][0] = p[i][0]; slots[i][1] = p[i][1] }; save(); say("slot ok") } }

    private fun shotSync(): Bitmap? {
        val latch = CountDownLatch(1); var out: Bitmap? = null
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) { try { val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace); out = hw?.copy(Bitmap.Config.ARGB_8888, false); hw?.recycle() } catch (e: Exception) {} finally { try { r.hardwareBuffer.close() } catch (e: Exception) {}; latch.countDown() } }
            override fun onFailure(errorCode: Int) { latch.countDown() }
        })
        latch.await(4, TimeUnit.SECONDS); return out
    }

    private fun px(b: Bitmap, x: Int, y: Int): Int = b.getPixel(x.coerceIn(0, b.width - 1), y.coerceIn(0, b.height - 1))
    private fun bright(c: Int) = Color.red(c) + Color.green(c) + Color.blue(c)
    private fun sat(c: Int): Float { val r = Color.red(c) / 255f; val g = Color.green(c) / 255f; val bl = Color.blue(c) / 255f; val mx = max(r, max(g, bl)); val mn = min(r, min(g, bl)); return if (mx == 0f) 0f else (mx - mn) / mx }
    private fun isFilled(c: Int): Boolean { val th = max((ref * 1.6f).toInt(), ref + 120); return bright(c) > th && sat(c) > 0.25f }

    private fun readBoard(b: Bitmap): IntArray {
        val br = IntArray(64); val col = IntArray(64)
        for (y in 0..7) for (x in 0..7) { val c = px(b, bx + x * cell, by + y * cell); col[y * 8 + x] = c; br[y * 8 + x] = bright(c) }
        ref = br.minOrNull() ?: 0; return IntArray(64) { if (isFilled(col[it])) 1 else 0 }
    }

    private fun readPiece(b: Bitmap, cx: Int, cy: Int): Solver.Piece? {
        val half = (cell * 1.5f).toInt(); val step = max(2, cell / 12)
        var x0 = Int.MAX_VALUE; var y0 = Int.MAX_VALUE; var x1 = -1; var y1 = -1
        for (y in (cy - half)..(cy + half) step step) for (x in (cx - half)..(cx + half) step step) {
            if (isFilled(px(b, x, y))) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
        }
        if (x1 < 0) return null
        val bw = x1 - x0 + step; val bh = y1 - y0 + step; val s0 = cell * scale / 100f
        val w = (bw / s0).roundToInt().coerceIn(1, 5); val h = (bh / s0).roundToInt().coerceIn(1, 5)
        val sw = bw / w.toFloat(); val sh = bh / h.toFloat()
        val raw = ArrayList<IntArray>()
        for (j in 0 until h) for (i in 0 until w) { if (isFilled(px(b, (x0 + (i + 0.5f) * sw).toInt(), (y0 + (j + 0.5f) * sh).toInt()))) raw.add(intArrayOf(i, j)) }
        if (raw.isEmpty()) return null
        val minI = raw.minOf { it[0] }; val minJ = raw.minOf { it[1] }
        val p = Solver.Piece(raw.maxOf { it[0] } - minI + 1, raw.maxOf { it[1] } - minJ + 1, raw.map { intArrayOf(it[0] - minI, it[1] - minJ) })
        p.cx = (x0 + minI * sw + p.w * sw / 2f).toInt(); p.cy = (y0 + minJ * sh + p.h * sh / 2f).toInt(); return p
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val path = Path(); path.moveTo(x1, y1); path.lineTo(x2, y2)
        val latch = CountDownLatch(1); var ok = false
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 100, 700)).build()
        val sent = dispatchGesture(g, object : AccessibilityService.GestureResultCallback() { override fun onCompleted(gd: GestureDescription?) { ok = true; latch.countDown() }; override fun onCancelled(gd: GestureDescription?) { latch.countDown() } }, null)
        if (!sent) return false; latch.await(3, TimeUnit.SECONDS); return ok
    }

    private fun toggle() {
        if (running) { stopAuto(); return }
        if (cell < 20 || slots[0][0] == 0) { say("kalibrasi dulu"); return }
        running = true; refreshUi(); setMin(true)
        Thread { while (running) { cycle(true, true); Thread.sleep(1500) }; refreshUi() }.start()
    }

    private fun stopAuto() { running = false; refreshUi(); say("stop") }
    private fun safeCycle(e: Boolean, a: Boolean) { try { cycle(e, a) } catch (ex: Exception) { say("err ${ex.message}") } }

    private fun cycle(execute: Boolean, auto: Boolean) {
        if (busy) return; busy = true
        try {
            ui.post { applyVis(true) }; Thread.sleep(250)
            val bmp = shotSync() ?: return; val board = readBoard(bmp)
            val pieces = arrayOfNulls<Solver.Piece>(3); val have = ArrayList<Int>()
            for (i in 0..2) { pieces[i] = readPiece(bmp, slots[i][0], slots[i][1]); if (pieces[i] != null) have.add(i) }
            bmp.recycle(); ui.post { applyVis(false) }
            if (!execute || have.isEmpty()) return
            val steps = Solver.solve(board, have, pieces.toList())
            for (s in steps) {
                if (auto && !running) break
                val p = pieces[s.pi] ?: continue
                val tx = bx + (s.x + (p.w - 1) / 2f) * cell
                val ty = by + (s.y + (p.h - 1) / 2f) * cell + off * 0.25f * cell
                if (!swipe(p.cx.toFloat(), p.cy.toFloat(), tx, ty)) say("gagal")
                Thread.sleep(450)
            }
            Thread.sleep(900)
        } finally { busy = false; ui.post { applyVis(false) } }
    }
}
