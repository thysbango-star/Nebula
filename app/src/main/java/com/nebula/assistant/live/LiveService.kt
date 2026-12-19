package com.nebula.assistant.live

import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.nebula.assistant.R
import com.nebula.assistant.wake.Notifications
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps Nebula Live running when you leave the app (microphone), and owns screen sharing (media projection):
 * one frame a second, only after you accept Android's own screen-sharing prompt. The notification has Stop.
 */
class LiveService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var lastFrame = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { Live.stop(); stopSelf(startId); return START_NOT_STICKY }
            ACTION_STOP_SCREEN -> { endScreen(); foreground(false); return START_NOT_STICKY }
            ACTION_SCREEN -> {
                foreground(true); startDelivered()
                if (Live.phase.value == Live.Phase.OFF) { stopSelf(startId); return START_NOT_STICKY }
                @Suppress("DEPRECATION") val data: Intent? = intent.getParcelableExtra("data")
                val code = intent.getIntExtra("code", 0)
                if (data != null) startScreen(code, data) else Live.setSource(Live.Source.NONE)
                return START_NOT_STICKY
            }
        }
        foreground(false); startDelivered()
        // Live was ended before this start reached us: only now is it safe to stop.
        if (Live.phase.value == Live.Phase.OFF) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun foreground(screen: Boolean) {
        val stop = PendingIntent.getService(this, 1, Intent(this, LiveService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, Notifications.CHANNEL_LISTENER)
            .setSmallIcon(R.drawable.ic_stat_nebula).setContentTitle("Nebula Live")
            .setContentText(if (screen) "Sharing your screen with Nebula" else "Listening — tap Stop to end")
            .setOngoing(true).setCategory(NotificationCompat.CATEGORY_CALL)
            .addAction(0, "Stop", stop).build()
        val type = if (Build.VERSION.SDK_INT >= 30) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or (if (screen) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        } else if (screen && Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        ServiceCompat.startForeground(this, 52, n, type)
    }

    private fun startScreen(code: Int, data: Intent) {
        val p = runCatching { getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data) }.getOrNull()
            ?: run { Live.setSource(Live.Source.NONE); return }
        projection = p
        val th = HandlerThread("live-screen").apply { start() }; thread = th
        val h = Handler(th.looper)
        p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { h.post { endScreen() }; Live.setSource(Live.Source.NONE) } }, h)
        val m = resources.displayMetrics
        val w = 720; val hgt = (720f * m.heightPixels / m.widthPixels).toInt()
        val r = ImageReader.newInstance(w, hgt, PixelFormat.RGBA_8888, 2); reader = r
        display = p.createVirtualDisplay("nebula-live", w, hgt, m.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h)
        r.setOnImageAvailableListener({ rd ->
            val img = runCatching { rd.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (now - lastFrame < 1000 || Live.source.value != Live.Source.SCREEN) return@setOnImageAvailableListener
                lastFrame = now
                val plane = img.planes[0]
                val rowPx = plane.rowStride / plane.pixelStride
                val bmp = Bitmap.createBitmap(rowPx, img.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
                val crop = Bitmap.createBitmap(bmp, 0, 0, img.width, img.height)
                val out = ByteArrayOutputStream().also { crop.compress(Bitmap.CompressFormat.JPEG, 70, it) }.toByteArray()
                Live.sendFrame(out, Live.Source.SCREEN)
                if (crop !== bmp) crop.recycle(); bmp.recycle()
            } finally { img.close() }
        }, h)
        Live.setSource(Live.Source.SCREEN)
    }

    private fun endScreen() {
        runCatching { display?.release() }; display = null
        runCatching { reader?.close() }; reader = null
        runCatching { projection?.stop() }; projection = null
        thread?.quitSafely(); thread = null
    }

    override fun onDestroy() { endScreen(); super.onDestroy() }

    companion object {
        const val ACTION_STOP = "nebula.live.STOP"
        const val ACTION_SCREEN = "nebula.live.SCREEN"
        const val ACTION_STOP_SCREEN = "nebula.live.STOP_SCREEN"

        // Android crashes the app if a service asked for with startForegroundService is stopped before it has called
        // startForeground. So starts still on their way are counted, and stop() leaves those to stop themselves.
        private val startsPending = AtomicInteger(0)
        private fun startDelivered() { startsPending.updateAndGet { (it - 1).coerceAtLeast(0) } }

        fun start(ctx: Context, intent: Intent = Intent(ctx, LiveService::class.java)) {
            startsPending.incrementAndGet()
            try { ContextCompat.startForegroundService(ctx, intent) } catch (e: RuntimeException) { startDelivered(); throw e }
        }

        fun stop(ctx: Context) { if (startsPending.get() == 0) ctx.stopService(Intent(ctx, LiveService::class.java)) }

        fun stopScreen(ctx: Context) { runCatching { ctx.startService(Intent(ctx, LiveService::class.java).setAction(ACTION_STOP_SCREEN)) } }
    }
}

/** Invisible: shows Android's screen-sharing prompt, then hands the answer to [LiveService]. Never starts on its own. */
class LiveScreenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION") startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), 9)
    }

    @Deprecated("platform API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK && data != null) {
            LiveService.start(this, Intent(this, LiveService::class.java).setAction(LiveService.ACTION_SCREEN).putExtra("code", resultCode).putExtra("data", data))
            // Go home so there's something to look at; Live keeps talking in the background.
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else Live.setSource(Live.Source.NONE)
        finish()
    }
}
