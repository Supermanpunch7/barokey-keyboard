package com.barokey.keyboard.capture

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.ContextCompat

/**
 * Invisible screen that opens Android's own capture dialog. On Android 14+ that dialog lists
 * the recent apps; picking one opens it and starts the capture.
 */
class CapturePermissionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        // Asked once: the notification is only the backup way to open a finished capture
        val prefs = getSharedPreferences("barokey_capture", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("notification_asked", false)
        ) {
            prefs.edit().putBoolean("notification_asked", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        } else {
            openCaptureDialog()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) openCaptureDialog()
    }

    private fun openCaptureDialog() {
        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            "'앱 하나'를 선택하고 캡처할 앱을 누르세요"
        } else {
            "시작을 누른 뒤 4초 안에 캡처할 앱을 여세요"
        }
        Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
        val manager = getSystemService(MediaProjectionManager::class.java)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE)
        } catch (_: Exception) {
            Toast.makeText(this, "이 기기에서는 화면 캡처를 지원하지 않습니다", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_CAPTURE && resultCode == RESULT_OK && data != null) {
            val service = Intent(this, ScreenCaptureService::class.java)
                .putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
            try {
                ContextCompat.startForegroundService(this, service)
            } catch (_: Exception) {
                Toast.makeText(this, "캡처를 시작하지 못했습니다", Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }

    private companion object {
        const val REQUEST_CAPTURE = 41
        const val REQUEST_NOTIFICATIONS = 42
    }
}
