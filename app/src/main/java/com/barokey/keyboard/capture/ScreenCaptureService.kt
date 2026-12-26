package com.barokey.keyboard.capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.barokey.keyboard.R
import java.io.File

/** Takes exactly one frame of the chosen app, stops the projection and opens the sketch screen. */
class ScreenCaptureService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler

    // Everything below is only touched on the worker thread
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var latest: Image? = null
    private var settled = false
    private var done = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("barokey-capture").apply { start() }
        worker = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_PROGRESS,
                buildNotification("화면 캡처 중", null),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } catch (_: Exception) {
            toast("캡처를 시작하지 못했습니다")
            stopSelf()
            return START_NOT_STICKY
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        worker.post {
            try {
                begin(resultCode, data)
            } catch (_: Exception) {
                fail("캡처를 시작하지 못했습니다")
            }
        }
        return START_NOT_STICKY
    }

    private fun begin(resultCode: Int, data: Intent) {
        if (projection != null) return
        val manager = getSystemService(MediaProjectionManager::class.java)
        val active = manager.getMediaProjection(resultCode, data) ?: return fail("캡처를 시작하지 못했습니다")
        projection = active
        active.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (!done) fail("캡처가 중단되었습니다")
            }

            override fun onCapturedContentResize(width: Int, height: Int) {
                if (!done && width > 0 && height > 0) resize(width, height)
            }
        }, worker)

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(metrics)
        val target = newReader(metrics.widthPixels, metrics.heightPixels)
        reader = target
        display = active.createVirtualDisplay(
            "barokey-capture",
            metrics.widthPixels,
            metrics.heightPixels,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            target.surface,
            null,
            worker
        )

        // Let the chosen app finish opening; a still screen sends no further frames, so the
        // most recent one is kept until then.
        val settleMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) 1500L else 4000L
        worker.postDelayed({
            settled = true
            if (latest != null) capture()
        }, settleMs)
        worker.postDelayed({ if (!done) fail("화면을 가져오지 못했습니다") }, settleMs + 6000L)
    }

    private fun newReader(width: Int, height: Int): ImageReader =
        ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3).apply {
            setOnImageAvailableListener({ source ->
                if (!done && source === reader) {
                    val image = source.acquireLatestImage()
                    if (image != null) {
                        latest?.close()
                        latest = image
                        if (settled) capture()
                    }
                }
            }, worker)
        }

    private fun resize(width: Int, height: Int) {
        val old = reader ?: return
        if (old.width == width && old.height == height) return
        val next = newReader(width, height)
        latest?.close()
        latest = null
        reader = next
        display?.resize(width, height, resources.displayMetrics.densityDpi)
        display?.surface = next.surface
        old.close()
    }

    private fun capture() {
        val image = latest ?: return
        if (done) return
        done = true
        try {
            val bitmap = toBitmap(image)
            release()
            if (isBlank(bitmap)) {
                toast("보안 화면이라 캡처할 수 없습니다")
            } else {
                CaptureSession.clearOldFiles(this)
                val file = CaptureSession.newFile(this, "raw-${System.currentTimeMillis()}.png")
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                openSketch(file)
            }
            bitmap.recycle()
        } catch (_: Exception) {
            toast("캡처를 저장하지 못했습니다")
        } catch (_: OutOfMemoryError) {
            toast("메모리가 부족해 캡처하지 못했습니다")
        }
        stopSelf()
    }

    private fun toBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val stridePixels = plane.rowStride / plane.pixelStride
        val padded = Bitmap.createBitmap(stridePixels, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        if (stridePixels == image.width) return padded
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return cropped
    }

    /** Protected apps (banking, video) come back completely black. */
    private fun isBlank(bitmap: Bitmap): Boolean {
        for (y in 1..40) for (x in 1..20) {
            val pixel = bitmap.getPixel(bitmap.width * x / 21, bitmap.height * y / 41)
            if (pixel and 0x00FFFFFF != 0) return false
        }
        return true
    }

    private fun openSketch(file: File) {
        val intent = Intent(this, SketchActivity::class.java)
            .putExtra(SketchActivity.EXTRA_PATH, file.absolutePath)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        // Backup way in, in case Android holds back a screen opened from the background.
        val tap = PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_READY, buildNotification("캡처 완료 · 눌러서 스케치하기", tap))
        mainHandler.post {
            try {
                startActivity(intent)
            } catch (_: Exception) {
                toast("알림에서 캡처를 열어주세요")
            }
        }
    }

    private fun buildNotification(text: String, tap: PendingIntent?): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "화면 캡처", NotificationManager.IMPORTANCE_LOW)
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_capture_simple)
            .setContentTitle("바로키")
            .setContentText(text)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
    }

    private fun fail(message: String) {
        done = true
        release()
        toast(message)
        stopSelf()
    }

    private fun release() {
        latest?.close()
        latest = null
        display?.release()
        display = null
        reader?.close()
        reader = null
        val active = projection
        projection = null
        active?.stop()
    }

    private fun toast(message: String) {
        mainHandler.post { Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroy() {
        worker.removeCallbacksAndMessages(null)
        worker.post {
            done = true
            release()
            thread.quitSafely()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val NOTIFICATION_READY = 72
        private const val NOTIFICATION_PROGRESS = 71
        private const val CHANNEL_ID = "capture"
    }
}
