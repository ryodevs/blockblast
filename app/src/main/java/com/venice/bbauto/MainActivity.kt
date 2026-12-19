package com.venice.bbauto

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 56, 32, 32)
        }
        root.addView(TextView(this).apply {
            text = "BB Auto\n\n" +
                    "1. Aktifkan aksesibilitas (panel 'BB' muncul di layar)\n" +
                    "2. Izin tangkap layar\n" +
                    "3. Buka Block Blast, tekan Mulai di panel\n\n" +
                    "Default = mode hint (kotak berwarna + nomor urutan, kamu drag sendiri).\n" +
                    "Auto:ON = bot drag sendiri.\n" +
                    "Kotak putih = papan & tray hasil deteksi; kalau meleset tekan Deteksi.\n" +
                    "Lift = offset jari saat drag (naikkan kalau piece jatuh terlalu atas).\n" +
                    "Sens = ambang deteksi blok.\n" +
                    "Tap 'BB' = minimize, geser 'BB' = pindah panel."
        })
        root.addView(btn("1. Izin aksesibilitas") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        root.addView(btn("2. Izin tangkap layar") {
            val m = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(m.createScreenCaptureIntent(), 7)
        })
        setContentView(root)
    }

    private fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 7 && res == RESULT_OK && data != null) {
            CaptureService.start(this, res, data)
            Toast.makeText(this, "Tangkap layar aktif. Buka Block Blast lalu tekan Mulai di panel.", Toast.LENGTH_LONG).show()
        }
    }
}
