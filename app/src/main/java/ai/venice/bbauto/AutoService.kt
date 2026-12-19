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

    private var bx = 0; private var by = 0; private var cell = 0
    private var scale = 55; private var off = 0
    private val slots = arrayOf(intArrayOf(0, 0), intArrayOf(0, 0), intArrayOf(0, 0))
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
        panel = null; bubble = null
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
        prefs().edit().putInt("bx", bx).putInt("by", by).putInt("cell", cell)
            .putInt("scale", scale).putInt("off", off)
            .putInt("sx0", slots[0][0]).putInt("sy0", slots[0][1])
            .putInt("sx1", slots[1][0]).putInt("sy1", slots[1][1])
            .putInt("sx2", slots[2][0]).putInt("sy2", slots[2][1]).apply()
    }

    private fun say(s: String) { ui.post { status?.text = s } }
    private fun refreshUi() {
        ui.post { btnAuto?.text = if (running) "STOP" else "AUTO"; bubble?.text = if (running) "STOP" else "BB" }
    }

    private fun lp(w: Int, h: Int, x: Int, y: Int): WindowManager.LayoutParams {
        val p = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START; p.x = x; p.y = y
        return p
    }

    private fun btn(t: String, f: () -> Unit): Button {
        val b = Button(this); b.text = t; b.textSize = 11f
        b.setAllCaps(false); b.setPadding(dp(8), dp(6), dp(8), dp(6))
        b.setOnClickListener { f() }; return b
    }

    private fun row(a: Button, b: Button): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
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
        panelLp = lp(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, dp(12), dp(90))
        bubbleLp = lp(dp(48), dp(48), dp(12), dp(90))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#EE0B1220")); setPadding(dp(8), dp(4), dp(8), dp(8)); setMinimumWidth(dp(200)) }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(TextView(this).apply { text = "BB AUTOPLAY"; setTextColor(Color.CYAN); textSize = 11f })
        status = TextView(this).apply { text = if (cell > 0) "siap" else "kalibrasi"; setTextColor(Color.LTGRAY); textSize = 9f }
        content.addView(status)
        btnAuto = btn("AUTO") { toggle() }
        content.addView(btnAuto)
        content.addView(btn("Kalibrasi papan") { calBoard() })
        content.addView(btn("Kalibrasi blok") { calSlots() })
        content.addView(row(btn("Tes baca") { Thread { safeCycle(false, false) }.start() }, btn("1 langkah") { Thread { safeCycle(true, false) }.start() }))
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(TextView(this).apply { text = "= BB AUTOPLAY"; setTextColor(Color.CYAN); textSize = 12f; setPadding(0, dp(8), dp(8), dp(8)) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Button(this).apply { text = "_"; setOnClickListener { setMin(true) } })
        box.addView(head); box.addView(content)
        makeDraggable(head, box, panelLp, null)
        panel = box; wm.addView(box, panelLp)
        val bb = TextView(this).apply { text = "BB"; gravity = Gravity.CENTER; textSize = 12f; setTextColor(Color.WHITE); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.BLUE); setStroke(dp(2), Color.WHITE) }; visibility = View.GONE }
        makeDraggable(bb, bb, bubbleLp) { setMin(false) }
        bubble = bb; wm.addView(bb, bubbleLp)
    }

    private fun setMin(m: Boolean) {
        minimized = m
        try { if (m) { bubbleLp.x = panelLp.x; bubbleLp.y = panelLp.y; wm.updateViewLayout(bubble!!, bubbleLp) } 
              else { panelLp.x = bubbleLp.x; panelLp.y = bubbleLp.y; wm.updateViewLayout(panel!!, panelLp) } } catch (e: Exception) {}
        applyVis()
    }

    private fun applyVis() {
        panel?.visibility = if (minimized) View.GONE else View.VISIBLE
        bubble?.visibility = if (!minimized) View.GONE else View.VISIBLE
    }

    private fun calBoard() {
        val prompts = listOf("Tap TENGAH sel kiri-atas papan", "Tap TENGAH sel kanan-bawah papan")
        capturePoints(prompts) { p -> bx = p[0][0]; by = p[0][1]; cell = (((p[1][0] - p[0][0]) + (p[1][1] - p[0][1])) / 14f).roundToInt(); if (cell < 20) say("gagal") else { save(); say("ok: $cell px") } }
    }

    private fun calSlots() {
        capturePoints(listOf("Tap blok 1", "Tap blok 2", "Tap blok 3")) { p -> for (i in 0..2) { slots[i][0] = p[i][0]; slots[i][1] = p[i][1] }; save(); say("slot ok") }
    }

    private fun capturePoints(prompts: List<String>, done: (List<IntArray>) -> Unit) {
        val pts = ArrayList<IntArray>(); val v = TextView(this).apply { text = prompts[0]; setBackgroundColor(Color.parseColor("#66000000")); setPadding(dp(16), dp(70), dp(16), 0) }
        wm.addView(v, lp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, 0, 0))
        v.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_DOWN) { pts.add(intArrayOf(e.rawX.toInt(), e.rawY.toInt())); if (pts.size >= prompts.size) { try { wm.removeView(v) } catch (ex: Exception) {}; done(pts) } else v.text = prompts[pts.size] }; true }
    }

    private fun autoCalibrate() {
        val w = resources.displayMetrics.widthPixels; val h = resources.displayMetrics.heightPixels
        cell = w / 10; bx = cell; by = (h * 0.25).toInt()
        for (i in 0..2) { slots[i][0] = (w * 0.2 + i * w * 0.3).toInt(); slots[i][1] = (h * 0.75).toInt() }; save(); say("Auto-cal ok")
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val path = Path(); path.moveTo(x1, y1); path.lineTo(x2, y2); path.lineTo(x2 + 1f, y2 + 1f)
        val latch = CountDownLatch(1); var ok = false
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 100, 700)).build()
        val sent = dispatchGesture(g, object : AccessibilityService.GestureResultCallback() { override fun onCompleted(gd: GestureDescription?) { ok = true; latch.countDown() }; override fun onCancelled(gd: GestureDescription?) { latch.countDown() } }, null)
        if (!sent) return false; latch.await(3, TimeUnit.SECONDS); return ok
    }

    private fun toggle() {
        if (running) { stopAuto(); return }
        if (cell < 20 || slots[0][0] == 0) { say("kalibrasi dulu"); return }
        running = true; refreshUi(); setMin(true)
        Thread { while (running) { safeCycle(true, true); var w = 0; while (running && w < 12) { Thread.sleep(100); w++ } }; refreshUi() }.start()
    }

    private fun stopAuto() { running = false; refreshUi(); say("stop") }
    private fun safeCycle(e: Boolean, a: Boolean) { try { cycle(e, a) } catch (ex: Exception) { say("err ${ex.message}") } }

    private fun cycle(execute: Boolean, auto: Boolean) {
        if (busy) return
        busy = true
        try {
            var shot: Bitmap? = null
            for (t in 0..3) { shot = shotSync(); if (shot != null) break; Thread.sleep(800) }
            val bmp = shot ?: return
            val board = readBoard(bmp)
            val pieces = arrayOfNulls<Solver.Piece>(3)
            val have = ArrayList<Int>()
            for (i in 0..2) { pieces[i] = readPiece(bmp, slots[i][0], slots[i][1]); if (pieces[i] != null) have.add(i) }
            bmp.recycle()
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
        } finally { busy = false }
    }

    private fun shotSync(): Bitmap? {
        val latch = CountDownLatch(1); var out: Bitmap? = null
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) { try { val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace); out = hw?.copy(Bitmap.Config.ARGB_8888, false); hw?.recycle() } catch (e: Exception) {} finally { try { r.hardwareBuffer.close() } catch (e: Exception) {}; latch.countDown() } }
            override fun onFailure(errorCode: Int) { latch.countDown() }
        })
        latch.await(4, TimeUnit.SECONDS); return out
    }
}
EOF
