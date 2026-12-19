package com.venice.bbauto

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var iv: ImageView
    private lateinit var status: TextView
    private var shot: Bitmap? = null
    private var mode = 0
    private val corners = ArrayList<Float>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 40, 28, 40)
        }
        status = TextView(this).apply { text = "1. izin aksesibilitas\n2. izin tangkap layar\n3. ambil gambar game\n4. kalibrasi papan & tray\n5. mulai" }
        root.addView(status)

        root.addView(btn("Izin aksesibilitas") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(btn("Izin tangkap layar") {
            val m = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(m.createScreenCaptureIntent(), 7)
        })
        root.addView(btn("Ambil gambar game (5 detik)") { grab() })

        iv = ImageView(this).apply { adjustViewBounds = true }
        iv.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) tap(e.x, e.y)
            true
        }
        root.addView(iv, LinearLayout.LayoutParams(-1, 0, 1f))

        root.addView(btn("Kalibrasi papan (2 sudut)") { mode = 1; corners.clear(); tip("Ketuk pojok kiri-atas lalu kanan-bawah papan") })
        root.addView(btn("Kalibrasi tray (2 sudut)") { mode = 2; corners.clear(); tip("Ketuk pojok kiri-atas lalu kanan-bawah area piece") })

        val sb = SeekBar(this).apply { max = 50; progress = 20 }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { AutoService.threshold = 0.25f + p / 100f }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        root.addView(TextView(this).apply { text = "sensitivitas deteksi" })
        root.addView(sb)

        root.addView(btn("Mulai") { toggle() })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }

    private fun tip(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun grab() {
        moveTaskToBack(true)
        Handler(Looper.getMainLooper()).postDelayed({
            val b = CaptureService.frame()
            if (b == null) { tip("Izin tangkap layar belum aktif"); return@postDelayed }
            shot = b.copy(Bitmap.Config.ARGB_8888, false)
            iv.setImageBitmap(shot)
            status.text = "Gambar diambil. Kalibrasi papan lalu tray, kemudian Mulai."
        }, 5000)
    }

    private fun tap(vx: Float, vy: Float) {
        val b = shot ?: return
        val inv = Matrix()
        iv.imageMatrix.invert(inv)
        val p = floatArrayOf(vx, vy)
        inv.mapPoints(p)
        if (p[0] < 0 || p[1] < 0 || p[0] > b.width || p[1] > b.height) return
        if (mode == 0) return
        corners.add(p[0]); corners.add(p[1])
        if (corners.size < 4) { tip("Satu sudut lagi"); return }
        val r = RectF(
            minOf(corners[0], corners[2]), minOf(corners[1], corners[3]),
            maxOf(corners[0], corners[2]), maxOf(corners[1], corners[3])
        )
        if (mode == 1) { Calib.saveBoard(this, r); tip("Papan tersimpan") } else { Calib.saveTray(this, r); tip("Tray tersimpan") }
        mode = 0; corners.clear()
    }

    private fun toggle() {
        if (AutoService.running) {
            AutoService.instance?.stop()
            status.text = "Berhenti."
            return
        }
        if (AutoService.instance == null) { tip("Aktifkan aksesibilitas dulu"); return }
        if (Calib.board(this) == null || Calib.tray(this) == null) { tip("Kalibrasi belum lengkap"); return }
        AutoService.instance?.start()
        status.text = "Berjalan. Buka Block Blast."
        moveTaskToBack(true)
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 7 && res == RESULT_OK && data != null) {
            CaptureService.start(this, res, data)
            tip("Izin aktif, tunggu sebentar lalu ambil gambar")
        }
    }
}
