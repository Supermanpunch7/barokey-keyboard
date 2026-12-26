package com.barokey.keyboard.capture

import android.app.NotificationManager
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.barokey.keyboard.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Draw on the capture, then send it back to the chat the capture was started from. */
class SketchActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var sketch: SketchView
    private lateinit var undoButton: TextView
    private lateinit var confirmButton: TextView
    private val swatches = mutableListOf<Pair<View, Int>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getSystemService(NotificationManager::class.java).cancel(ScreenCaptureService.NOTIFICATION_READY)
        val bitmap = intent.getStringExtra(EXTRA_PATH)?.let { BitmapFactory.decodeFile(it) }
        if (bitmap == null) {
            Toast.makeText(this, "캡처 이미지를 찾을 수 없습니다", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        sketch = SketchView(this, bitmap).apply { onStrokesChanged = { refreshTools() } }
        setContentView(buildContent())
        refreshTools()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancelCapture()
        })
    }

    private fun buildContent(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.app_bg))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val tools = row()
        for ((color, name) in PEN_COLORS) {
            val swatch = View(this).apply {
                contentDescription = name
                setOnClickListener {
                    sketch.penColor = color
                    refreshTools()
                }
            }
            swatches += swatch to color
            tools.addView(swatch, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
        }
        tools.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        undoButton = button("↩ 되돌리기", R.color.app_surface_alt) { sketch.undo() }
        tools.addView(undoButton)

        val actions = row()
        actions.addView(
            button("취소", R.color.app_surface_alt) { cancelCapture() },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(10) }
        )
        confirmButton = button("확인", R.color.kb_accent) { confirm() }
        actions.addView(confirmButton, LinearLayout.LayoutParams(0, dp(48), 2f))

        root.addView(tools)
        root.addView(sketch, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(actions)
        return root
    }

    private fun row() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(10))
    }

    private fun button(label: String, colorRes: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(ContextCompat.getColor(context, colorRes))
        }
        setOnClickListener { onClick() }
    }

    private fun refreshTools() {
        undoButton.alpha = if (sketch.hasStrokes) 1f else 0.4f
        for ((view, color) in swatches) {
            val selected = color == sketch.penColor
            view.isSelected = selected
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(dp(if (selected) 3 else 1), if (selected) Color.WHITE else Color.GRAY)
            }
        }
    }

    private fun confirm() {
        if (!confirmButton.isEnabled) return
        confirmButton.isEnabled = false
        confirmButton.text = "첨부 중…"
        val mime = CaptureSession.outputMime
        uiScope.launch {
            val file = try {
                val rendered = sketch.render()
                withContext(Dispatchers.IO) { save(rendered, mime) }
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
            if (file == null) {
                confirmButton.isEnabled = true
                confirmButton.text = "확인"
                Toast.makeText(this@SketchActivity, "이미지를 저장하지 못했습니다", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (CaptureSession.targetAcceptsImages) {
                CaptureSession.setPending(file, mime)
                if (returnToTarget()) {
                    Toast.makeText(applicationContext, "입력창을 누르면 캡처가 첨부됩니다", Toast.LENGTH_SHORT).show()
                } else {
                    share(file, mime)
                }
            } else {
                share(file, mime)
            }
            finish()
        }
    }

    private fun save(bitmap: Bitmap, mime: String): File {
        val isPng = mime == "image/png"
        val file = CaptureSession.newFile(
            this, "barokey-${System.currentTimeMillis()}.${if (isPng) "png" else "jpg"}"
        )
        file.outputStream().use {
            bitmap.compress(if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it)
        }
        return file
    }

    private fun cancelCapture() {
        returnToTarget()
        finish()
    }

    /** Brings the original app to the front as it was left. */
    private fun returnToTarget(): Boolean {
        val target = CaptureSession.targetPackage ?: return false
        val launch = packageManager.getLaunchIntentForPackage(target) ?: return false
        return try {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun share(file: File, mime: String) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("capture", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val direct = CaptureSession.targetPackage?.let { Intent(send).setPackage(it) }
        try {
            if (direct != null && direct.resolveActivity(packageManager) != null) {
                startActivity(direct)
            } else {
                startActivity(Intent.createChooser(send, "캡처 보내기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } catch (_: Exception) {
            Toast.makeText(applicationContext, "공유할 수 있는 앱이 없습니다", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_PATH = "path"
        private val PEN_COLORS = listOf(
            Color.rgb(255, 59, 48) to "빨강",
            Color.rgb(255, 204, 0) to "노랑",
            Color.rgb(59, 130, 246) to "파랑",
            Color.WHITE to "흰색",
            Color.BLACK to "검정"
        )
    }
}
