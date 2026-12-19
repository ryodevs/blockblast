package ai.venice.bbauto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max

class AutoService : AccessibilityService() {

    companion object { var alive = false }

    private lateinit var wm: WindowManager
    private var status: TextView? = null
    private var btnAuto: Button? = null

    private var bx = 0; private var by = 0; private var cell = 0
    private var slots = arrayOf(intArrayOf(0, 0), intArrayOf(0, 0), intArrayOf(0, 0))
    private var running = false
    private val ui = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        alive = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        load()
        buildMenu()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { alive = false; running = false; super.onDestroy() }

    private fun prefs() = getSharedPreferences("bb", MODE_PRIVATE)
    private fun load() {
        val p = prefs()
        bx = p.getInt("bx", 0); by = p.getInt("by", 0); cell = p.getInt("cell", 0)
        for (i in 0..2) { slots[i][0] = p.getInt("sx$i", 0); slots[i][1] = p.getInt("sy$i", 0) }
    }
    private fun save() {
        prefs().edit()
            .putInt("bx", bx).putInt("by", by).putInt("cell", cell)
            .putInt("sx0", slots[0][0]).putInt("sy0", slots[0][1])
            .putInt("sx1", slots[1][0]).putInt("sy1", slots[1][1])
            .putInt("sx2", slots[2][0]).putInt("sy2", slots[2][1])
            .apply()
    }

    private fun params(w: Int, h: Int, x: Int, y: Int) =
        WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; this.x = x; this.y = y }

    private var isExpanded = true

    private fun buildMenu() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#EE0B1220"))
            setPadding(24, 20, 24, 20)
        }
        
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(TextView(this).apply { text = "BB AUTOPLAY"; setTextColor(Color.parseColor("#3FD0FF")); textSize = 11f })
        status = TextView(this).apply { text = if (cell > 0) "siap" else "kalibrasi"; setTextColor(Color.parseColor("#8FA0C0")); textSize = 9f }
        content.addView(status)
        btnAuto = Button(this).apply { text = "AUTO"; setOnClickListener { toggle() } }
        content.addView(btnAuto)
        content.addView(Button(this).apply { text = "Kalibrasi"; setOnClickListener { calBoard() } })
        content.addView(Button(this).apply { text = "AutoCal"; setOnClickListener { autoCalibrate() } })
        
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnClose = Button(this).apply { text = "X"; setOnClickListener { toggleMenu(box, content) } }
        header.addView(btnClose)
        box.addView(header)
        box.addView(content)

        wm.addView(box, params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, 20, 240))

        var dx = 0f; var dy = 0f; var sx = 0f; var sy = 0f
        box.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = e.rawX; sy = e.rawY; if (!isExpanded) { toggleMenu(box, content); true } else false }
                MotionEvent.ACTION_MOVE -> {
                    val lp = box.layoutParams as WindowManager.LayoutParams
                    lp.x = (lp.x + e.rawX - sx).toInt(); lp.y = (lp.y + e.rawY - sy).toInt()
                    sx = e.rawX; sy = e.rawY; wm.updateViewLayout(box, lp); true
                }
                else -> false
            }
        }
    }

    private fun toggleMenu(box: LinearLayout, content: LinearLayout) {
        isExpanded = !isExpanded
        content.visibility = if (isExpanded) View.VISIBLE else View.GONE
    }

    private fun toastUi(s: String) = ui.post { status?.text = s }

    private fun showDebugCircle(x: Float, y: Float) {
        val view = View(this).apply {
            setBackgroundColor(Color.RED)
            layoutParams = WindowManager.LayoutParams(
                20, 20, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START; this.x = x.toInt() - 10; this.y = y.toInt() - 10 }
        }
        wm.addView(view, view.layoutParams)
        ui.postDelayed({ wm.removeView(view) }, 1000)
    }

    private fun dragTo(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        showDebugCircle(fromX, fromY)
        showDebugCircle(toX, toY)

        val path = Path()
        path.moveTo(fromX, fromY)
        path.lineTo(toX, toY)
        path.lineTo(toX + 1f, toY + 1f)

        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 500))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun capturePoints(n: Int, done: (List<IntArray>) -> Unit) {
        val pts = ArrayList<IntArray>()
        val v = View(this)
        v.setBackgroundColor(Color.parseColor("#33000000"))
        wm.addView(v, params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, 0, 0))
        toastUi("tap $n titik")
        v.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) {
                pts.add(intArrayOf(e.rawX.toInt(), e.rawY.toInt()))
                if (pts.size >= n) { wm.removeView(v); ui.post { done(pts) } }
                else toastUi("${pts.size}/$n")
            }
            true
        }
    }

    private fun calBoard() = capturePoints(2) { p ->
        bx = p[0][0]; by = p[0][1]
        cell = max(8, abs(p[1][0] - p[0][0]) / 7)
        save(); toastUi("papan ok: $cell px")
    }

    private fun calSlots() = capturePoints(3) { p ->
        for (i in 0..2) { slots[i][0] = p[i][0]; slots[i][1] = p[i][1] }
        save(); toastUi("slot ok")
    }

    private fun autoCalibrate() {
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        cell = w / 10
        bx = cell
        by = (h * 0.25).toInt()
        for (i in 0..2) {
            slots[i][0] = (w * 0.2 + i * w * 0.3).toInt()
            slots[i][1] = (h * 0.75).toInt()
        }
        save()
        toastUi("Auto-cal selesai")
    }

    private fun shot(cb: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { cb(null); return }
        takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor,
            object : android.accessibilityservice.AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: android.accessibilityservice.AccessibilityService.ScreenshotResult) {
                    val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                    val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    r.hardwareBuffer.close()
                    cb(copy)
                }
                override fun onFailure(err: Int) { cb(null) }
            })
    }

    private fun px(b: Bitmap, x: Int, y: Int): Int {
        val xx = x.coerceIn(0, b.width - 1); val yy = y.coerceIn(0, b.height - 1)
        return b.getPixel(xx, yy)
    }
    private fun bright(c: Int) = Color.red(c) + Color.green(c) + Color.blue(c)
    private fun sat(c: Int): Float {
        val r = Color.red(c) / 255f; val g = Color.green(c) / 255f; val bl = Color.blue(c) / 255f
        val mx = max(r, max(g, bl)); val mn = minOf(r, g, bl)
        return if (mx == 0f) 0f else (mx - mn) / mx
    }

    private fun readBoard(b: Bitmap): IntArray {
        val colors = IntArray(64)
        for (y in 0..7) for (x in 0..7)
            colors[y * 8 + x] = px(b, bx + x * cell + cell / 2, by + y * cell + cell / 2)
        val br = IntArray(64) { bright(colors[it]) }.sortedArray()
        val median = br[32]
        return IntArray(64) { i -> if (br[i] > median * 1.45 && sat(colors[i]) > 0.28f) 1 else 0 }
    }

    private fun readPiece(b: Bitmap, cx: Int, cy: Int): Solver.Piece? {
        val cells = ArrayList<IntArray>()
        for (y in -2..2) for (x in -2..2) {
            val c = px(b, cx + x * cell, cy + y * cell)
            if (sat(c) > 0.28f && bright(c) > 170) cells.add(intArrayOf(x + 2, y + 2))
        }
        if (cells.isEmpty()) return null
        val minX = cells.minOf { it[0] }; val minY = cells.minOf { it[1] }
        val w = cells.maxOf { it[0] } - minX + 1
        val h = cells.maxOf { it[1] } - minY + 1
        val norm = cells.map { intArrayOf(it[0] - minX, it[1] - minY) }
        return Solver.Piece(w, h, norm)
    }

    private fun toggle() {
        if (running) { running = false; btnAuto?.text = "AUTO"; toastUi("stop"); return }
        if (cell == 0 || slots[0][0] == 0) { toastUi("kalibrasi dulu"); return }
        running = true; btnAuto?.text = "STOP"; toastUi("jalan")
        Thread {
            while (running) {
                try { playOnce() } catch (e: Exception) { toastUi("err ${e.message}") }
                Thread.sleep(1500)
            }
        }.start()
    }

    private fun playOnce() {
        var bmp: Bitmap? = null
        shot { bmp = it }
        var guard = 0
        while (bmp == null && guard++ < 40) Thread.sleep(50)
        val b = bmp ?: return

        val board = readBoard(b)
        val pieces = arrayOfNulls<Solver.Piece>(3)
        val have = ArrayList<Int>()
        for (i in 0..2) {
            pieces[i] = readPiece(b, slots[i][0], slots[i][1])
            if (pieces[i] != null) have.add(i)
        }
        b.recycle()
        if (have.isEmpty()) { toastUi("blok tak terdeteksi"); return }

        val steps = Solver.solve(board, have, pieces.toList())
        if (steps.isEmpty()) { toastUi("buntu"); return }
        toastUi("${steps.size} langkah")

        for (s in steps) {
            dragTo(
                slots[s.pi][0].toFloat(), slots[s.pi][1].toFloat(),
                (bx + s.x * cell + cell / 2).toFloat(), (by + s.y * cell + cell / 2).toFloat()
            )
            Thread.sleep(1200)
        }
    }
}