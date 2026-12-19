package com.venice.bbauto

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics

class CaptureService : Service() {

    companion object {
        private const val CH = "bbauto"
        @Volatile private var latest: Bitmap? = null
        @Volatile var ready = false

        fun frame(): Bitmap? = latest

        fun start(ctx: Context, resultCode: Int, data: Intent) {
            val i = Intent(ctx, CaptureService::class.java)
                .putExtra("code", resultCode)
                .putExtra("data", data)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
            else ctx.startService(i)
        }
    }

    private var proj: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notif())
        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data") ?: return START_STICKY

        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mgr.getMediaProjection(code, data) ?: return START_STICKY
        proj = p

        val dm = resources.displayMetrics
        val rm = DisplayMetrics(); (getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(rm); val w = rm.widthPixels
        val h = rm.heightPixels

        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = r

        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { release() }
        }, null)

        vd = p.createVirtualDisplay("bbauto", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)

        r.setOnImageAvailableListener({ ir ->
            val img = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val plane = img.planes[0]
                val rowStride = plane.rowStride
                val pixStride = plane.pixelStride
                val pad = rowStride - pixStride * img.width
                val tmp = Bitmap.createBitmap(img.width + pad / pixStride, img.height, Bitmap.Config.ARGB_8888)
                tmp.copyPixelsFromBuffer(plane.buffer)
                latest = Bitmap.createBitmap(tmp, 0, 0, img.width, img.height)
            } catch (_: Throwable) {
            } finally {
                img.close()
            }
        }, null)

        ready = true
        return START_STICKY
    }

    private fun notif(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mgr.createNotificationChannel(NotificationChannel(CH, "BB Auto", NotificationManager.IMPORTANCE_LOW))
        }
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CH) else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setContentTitle("BB Auto").setContentText("Menangkap layar").setSmallIcon(android.R.drawable.ic_menu_camera).build()
    }

    private fun release() {
        ready = false
        try { vd?.release() } catch (_: Throwable) {}
        try { reader?.close() } catch (_: Throwable) {}
        try { proj?.stop() } catch (_: Throwable) {}
        vd = null; reader = null; proj = null; latest = null
    }

    override fun onDestroy() { release(); super.onDestroy() }
}
