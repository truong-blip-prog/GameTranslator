package com.gametranslator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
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
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.concurrent.atomic.AtomicBoolean

class OverlayCaptureService : Service() {
    companion object {
        const val ACTION_START = "com.gametranslator.START"
        const val ACTION_STOP = "com.gametranslator.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "translation_capture"
        private const val NOTIFICATION_ID = 41
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val processing = AtomicBoolean(false)
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private lateinit var translator: Translator
    private lateinit var worker: HandlerThread
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var windowManager: WindowManager? = null
    private var overlay: TextView? = null
    private var lastSource = ""
    private var shuttingDown = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        worker = HandlerThread("game-text-recognition").also { it.start() }
        translator = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage("en").setTargetLanguage("vi").build()
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopCapture()
            ACTION_START -> {
                startAsForeground()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data = intent.projectionData()
                if (data == null) {
                    stopCapture()
                    return START_NOT_STICKY
                }
                startCapture(resultCode, data)
            }
        }
        return START_NOT_STICKY
    }

    private fun Intent.projectionData(): Intent? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") (getParcelableExtra(EXTRA_RESULT_DATA) as? Intent)

    private fun startAsForeground() {
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("Game Translator đang hoạt động")
            .setContentText("Đang nhận diện chữ để dịch English → Vietnamese")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        if (!Settings.canDrawOverlays(this)) {
            showMessage("Cần cấp quyền hiển thị trên ứng dụng khác.")
            stopCapture()
            return
        }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            val metrics = resources.displayMetrics
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader?.setOnImageAvailableListener(
                { reader -> processFrame(reader.acquireLatestImage()) }, Handler(worker.looper)
            )
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    mainHandler.post { stopCapture() }
                }
            }, mainHandler)
            virtualDisplay = projection?.createVirtualDisplay(
                "GameTranslatorCapture", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, mainHandler
            )
            showOverlay()
            translator.downloadModelIfNeeded()
                .addOnFailureListener { showMessage("Không tải được model dịch. Kiểm tra kết nối rồi thử lại.") }
        } catch (_: Exception) {
            showMessage("Không thể bắt đầu chia sẻ màn hình trên thiết bị này.")
            stopCapture()
        }
    }

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val text = TextView(this).apply {
            text = "Game Translator · đang chờ chữ tiếng Anh…"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xD91B252E.toInt())
            setPadding(18, 12, 18, 12)
            maxLines = 5
            elevation = 12f
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.88f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 90 }
        text.setOnTouchListener(DragListener(params))
        overlay = text
        try {
            windowManager?.addView(text, params)
        } catch (_: Exception) {
            overlay = null
            stopCapture()
        }
    }

    private inner class DragListener(private val params: WindowManager.LayoutParams) : View.OnTouchListener {
        private var startX = 0
        private var startY = 0
        private var downX = 0f
        private var downY = 0f
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y; downX = event.rawX; downY = event.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (event.rawX - downX).toInt()
                    params.y = startY + (event.rawY - downY).toInt()
                    try { windowManager?.updateViewLayout(view, params) } catch (_: Exception) { }
                    return true
                }
            }
            return event.action == MotionEvent.ACTION_UP
        }
    }

    private fun processFrame(image: Image?) {
        if (image == null) return
        if (!processing.compareAndSet(false, true)) {
            image.close()
            return
        }
        val bitmap = image.toBitmap()
        image.close()
        if (bitmap == null) {
            processing.set(false)
            return
        }
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    val source = result.textBlocks.joinToString("\n") { it.text.trim() }.trim()
                    if (source.isNotBlank() && source != lastSource) {
                        lastSource = source
                        translator.translate(source)
                            .addOnSuccessListener { translated -> showMessage(translated) }
                            .addOnFailureListener { showMessage("Dịch thất bại. Hãy thử lại sau.") }
                    }
                }
                .addOnCompleteListener {
                    bitmap.recycle()
                    processing.set(false)
                }
        } catch (_: Exception) {
            bitmap.recycle()
            processing.set(false)
        }
    }

    private fun Image.toBitmap(): Bitmap? = try {
        val plane = planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPixels = rowStride / pixelStride
        val padded = Bitmap.createBitmap(rowPixels, height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, width, height)
        padded.recycle()
        cropped
    } catch (_: Exception) { null }

    private fun showMessage(message: String) {
        mainHandler.post { overlay?.text = message }
    }

    private fun stopCapture() {
        if (shuttingDown) return
        shuttingDown = true
        virtualDisplay?.release(); virtualDisplay = null
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close(); imageReader = null
        projection?.let {
            projection = null
            try { it.stop() } catch (_: Exception) { }
        }
        overlay?.let { view -> try { windowManager?.removeView(view) } catch (_: Exception) { } }
        overlay = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Game translation", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        virtualDisplay?.release()
        imageReader?.close()
        projection?.let { try { it.stop() } catch (_: Exception) { } }
        overlay?.let { try { windowManager?.removeView(it) } catch (_: Exception) { } }
        if (::translator.isInitialized) translator.close()
        if (::worker.isInitialized) worker.quitSafely()
        if (::recognizer.isInitialized) recognizer.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
