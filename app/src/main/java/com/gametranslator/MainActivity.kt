package com.gametranslator

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private val projectionRequest = 4102
    private val overlayRequest = 4103

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        status = findViewById(R.id.statusText)
        findViewById<Button>(R.id.startButton).setOnClickListener { requestOverlayPermission() }
        findViewById<Button>(R.id.stopButton).setOnClickListener {
            startService(Intent(this, OverlayCaptureService::class.java).setAction(OverlayCaptureService.ACTION_STOP))
            status.text = "Đã dừng dịch."
        }
    }

    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            status.text = "Vui lòng bật quyền hiển thị trên ứng dụng khác, sau đó quay lại."
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            @Suppress("DEPRECATION")
            startActivityForResult(intent, overlayRequest)
            return
        }
        requestScreenCapture()
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), projectionRequest)
    }

    @Deprecated("Uses the activity result API required by the system permission flow")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == overlayRequest) {
            if (Settings.canDrawOverlays(this)) requestScreenCapture()
            else status.text = "Chưa có quyền overlay. Bạn có thể thử lại khi sẵn sàng."
        } else if (requestCode == projectionRequest) {
            if (resultCode == Activity.RESULT_OK && data != null) {
                val serviceIntent = Intent(this, OverlayCaptureService::class.java).apply {
                    action = OverlayCaptureService.ACTION_START
                    putExtra(OverlayCaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(OverlayCaptureService.EXTRA_RESULT_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
                else startService(serviceIntent)
                status.text = "Đang dịch · chuyển sang game để sử dụng overlay."
            } else status.text = "Bạn đã từ chối chia sẻ màn hình."
        }
    }
}
