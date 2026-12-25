package com.barokey.keyboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.barokey.keyboard.R
import com.barokey.keyboard.data.Prefs

interface KeyboardListener {
    fun onKeyChar(text: String, isLongPress: Boolean)
    fun onShiftClick()
    fun onBackspace()
    fun onSpace()
    fun onEnter()
    fun onToggleLanguage()
    fun onToggleSymbols()
    fun onToggleSymbolsPage()
    fun onToggleAutoCorrect()
    fun onManualCorrectClick()
    fun onUndoClick()
    fun onOpenSettingsClick()
}

enum class ShiftState {
    OFF,
    ONCE,
    LOCKED
}

class BaroKeyKeyboardView(
    context: Context,
    private val listener: KeyboardListener
) : LinearLayout(context) {

    private val handler = Handler(Looper.getMainLooper())
    private var currentMode: KeyboardMode = KeyboardMode.KOREAN
    private var shiftState: ShiftState = ShiftState.OFF
    private var enterLabel: String = "↵"

    private val toolbarAutoBtn: TextView
    private val toolbarStatusText: TextView
    private val toolbarUndoBtn: TextView
    private val toolbarFixNowBtn: TextView
    private val toolbarSettingsBtn: TextView
    private val keysContainer: LinearLayout

    private var activeRepeatRunnable: Runnable? = null
    private var activeLongPressRunnable: Runnable? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(ContextCompat.getColor(context, R.color.kb_bg))
        setPadding(dp(3), dp(4), dp(3), dp(10))

        // --- Top AI Toolbar ---
        val toolbar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.kb_toolbar_bg))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply {
                bottomMargin = dp(4)
            }
        }

        toolbarAutoBtn = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = ContextCompat.getDrawable(context, R.drawable.bg_pill_btn)
            setOnClickListener {
                vibrateLight()
                listener.onToggleAutoCorrect()
            }
        }

        toolbarStatusText = TextView(context).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.kb_key_hint))
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(6), 0)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        toolbarUndoBtn = TextView(context).apply {
            text = "↩ 되돌리기"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.kb_warn))
            background = ContextCompat.getDrawable(context, R.drawable.bg_pill_btn)
            setPadding(dp(9), dp(5), dp(9), dp(5))
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                vibrateLight()
                listener.onUndoClick()
            }
        }

        toolbarFixNowBtn = TextView(context).apply {
            text = "✨ 교정"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.kb_key_text))
            background = ContextCompat.getDrawable(context, R.drawable.bg_pill_btn)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                vibrateLight()
                listener.onManualCorrectClick()
            }
        }

        toolbarSettingsBtn = TextView(context).apply {
            text = "⚙"
            textSize = 16f
            setTextColor(ContextCompat.getColor(context, R.color.kb_key_hint))
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(context, R.drawable.bg_pill_btn)
            layoutParams = LayoutParams(dp(34), dp(32))
            setOnClickListener {
                vibrateLight()
                listener.onOpenSettingsClick()
            }
        }

        toolbar.addView(toolbarAutoBtn)
        toolbar.addView(toolbarStatusText)
        toolbar.addView(toolbarUndoBtn)
        toolbar.addView(toolbarFixNowBtn)
        toolbar.addView(toolbarSettingsBtn)
        addView(toolbar)

        // --- Keys Container ---
        keysContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        addView(keysContainer)

        renderKeys()
        updateAutoCorrectBadge(Prefs.isAutoCorrectEnabled(context))
    }

    fun setKeyboardState(mode: KeyboardMode, shift: ShiftState, enterActionLabel: String = enterLabel) {
        val needsRebuild = (mode != currentMode) || (shift != shiftState) || (enterActionLabel != enterLabel)
        currentMode = mode
        shiftState = shift
        enterLabel = enterActionLabel
        if (needsRebuild) {
            renderKeys()
        }
    }

    fun refreshDimensions() {
        renderKeys()
    }

    fun updateAutoCorrectBadge(enabled: Boolean) {
        if (enabled) {
            toolbarAutoBtn.text = "✨ 자동"
            toolbarAutoBtn.setTextColor(ContextCompat.getColor(context, R.color.kb_accent))
        } else {
            toolbarAutoBtn.text = "✨ 꺼짐"
            toolbarAutoBtn.setTextColor(ContextCompat.getColor(context, R.color.kb_key_hint))
        }
    }

    fun showStatus(message: String, colorRes: Int = R.color.kb_key_hint, clickableToSettings: Boolean = false) {
        toolbarStatusText.text = message
        toolbarStatusText.setTextColor(ContextCompat.getColor(context, colorRes))
        if (clickableToSettings) {
            toolbarStatusText.setOnClickListener { listener.onOpenSettingsClick() }
        } else {
            toolbarStatusText.setOnClickListener(null)
            toolbarStatusText.isClickable = false
        }
    }

    fun setUndoVisible(visible: Boolean) {
        toolbarUndoBtn.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun renderKeys() {
        cancelTimers()
        keysContainer.removeAllViews()

        val rows = KeyboardLayouts.rowsFor(currentMode)
        val rowHeightDp = if (Prefs.isLargeHeight(context)) 56 else 50
        val keyMarginH = dp(2)
        val rowMarginV = dp(3)

        rows.forEachIndexed { rowIdx, rowKeys ->
            val rowLayout = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(rowHeightDp)).apply {
                    topMargin = rowMarginV
                    bottomMargin = rowMarginV
                    // Slightly indent 9-key middle row (Korean/English) like Samsung/Gboard
                    if (rowIdx == 1 && rowKeys.size == 9) {
                        marginStart = dp(16)
                        marginEnd = dp(16)
                    }
                }
            }

            rowKeys.forEach { spec ->
                val keyView = createKeyView(spec)
                val lp = LayoutParams(0, LayoutParams.MATCH_PARENT, spec.weight).apply {
                    marginStart = keyMarginH
                    marginEnd = keyMarginH
                }
                rowLayout.addView(keyView, lp)
            }

            keysContainer.addView(rowLayout)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createKeyView(spec: KeySpec): View {
        val container = FrameLayout(context)
        val isShifted = shiftState != ShiftState.OFF

        val bgRes = when (spec.action) {
            KeyAction.ENTER -> R.drawable.bg_key_enter
            KeyAction.SHIFT -> if (isShifted) R.drawable.bg_key_shift_active else R.drawable.bg_key_special
            KeyAction.BACKSPACE,
            KeyAction.MODE_SYMBOLS,
            KeyAction.MODE_SYMBOLS_PAGE,
            KeyAction.MODE_LANG -> R.drawable.bg_key_special
            KeyAction.CHAR, KeyAction.SPACE -> R.drawable.bg_key_normal
        }
        container.background = ContextCompat.getDrawable(context, bgRes)

        val displayLabel = when (spec.action) {
            KeyAction.ENTER -> enterLabel
            KeyAction.SHIFT -> when (shiftState) {
                ShiftState.LOCKED -> "⇪"
                ShiftState.ONCE -> "⬆"
                ShiftState.OFF -> "⇧"
            }
            else -> if (isShifted) spec.shiftLabel else spec.label
        }

        val mainText = TextView(context).apply {
            text = displayLabel
            gravity = Gravity.CENTER
            setTextColor(
                when {
                    spec.action == KeyAction.ENTER -> Color.WHITE
                    spec.action == KeyAction.SHIFT && isShifted -> ContextCompat.getColor(context, R.color.kb_accent)
                    spec.action == KeyAction.SPACE -> ContextCompat.getColor(context, R.color.kb_key_hint)
                    else -> ContextCompat.getColor(context, R.color.kb_key_text)
                }
            )
            setTextSize(
                TypedValue.COMPLEX_UNIT_SP,
                when (spec.action) {
                    KeyAction.SPACE -> 13f
                    KeyAction.MODE_SYMBOLS, KeyAction.MODE_SYMBOLS_PAGE, KeyAction.MODE_LANG -> 13f
                    KeyAction.ENTER -> if (enterLabel.length > 1) 14f else 20f
                    KeyAction.SHIFT, KeyAction.BACKSPACE -> 19f
                    KeyAction.CHAR -> 20f
                }
            )
            typeface = if (spec.action == KeyAction.ENTER || spec.action == KeyAction.MODE_LANG) {
                Typeface.DEFAULT_BOLD
            } else {
                Typeface.DEFAULT
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        container.addView(mainText)

        if (!spec.hint.isNullOrEmpty()) {
            val hintText = TextView(context).apply {
                text = spec.hint
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(ContextCompat.getColor(context, R.color.kb_key_hint))
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                ).apply {
                    topMargin = dp(2)
                    marginEnd = dp(4)
                }
            }
            container.addView(hintText)
        }

        var longPressFired = false

        container.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    longPressFired = false
                    cancelTimers()

                    when (spec.action) {
                        KeyAction.BACKSPACE -> {
                            vibrateLight()
                            listener.onBackspace()
                            val repeat = object : Runnable {
                                override fun run() {
                                    vibrateLight()
                                    listener.onBackspace()
                                    handler.postDelayed(this, 60L)
                                }
                            }
                            activeRepeatRunnable = repeat
                            handler.postDelayed(repeat, 380L)
                        }
                        KeyAction.SHIFT -> {
                            vibrateLight()
                            listener.onShiftClick()
                        }
                        KeyAction.CHAR -> {
                            if (spec.longPressOutput != null) {
                                val lpRunnable = Runnable {
                                    longPressFired = true
                                    vibrateMedium()
                                    listener.onKeyChar(spec.longPressOutput, true)
                                }
                                activeLongPressRunnable = lpRunnable
                                handler.postDelayed(lpRunnable, 380L)
                            }
                        }
                        else -> Unit
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    cancelTimers()
                    if (!longPressFired) {
                        when (spec.action) {
                            KeyAction.CHAR -> {
                                vibrateLight()
                                val out = if (shiftState != ShiftState.OFF) spec.shiftOutput else spec.output
                                listener.onKeyChar(out, false)
                            }
                            KeyAction.SPACE -> {
                                vibrateLight()
                                listener.onSpace()
                            }
                            KeyAction.ENTER -> {
                                vibrateLight()
                                listener.onEnter()
                            }
                            KeyAction.MODE_LANG -> {
                                vibrateLight()
                                listener.onToggleLanguage()
                            }
                            KeyAction.MODE_SYMBOLS -> {
                                vibrateLight()
                                listener.onToggleSymbols()
                            }
                            KeyAction.MODE_SYMBOLS_PAGE -> {
                                vibrateLight()
                                listener.onToggleSymbolsPage()
                            }
                            KeyAction.SHIFT, KeyAction.BACKSPACE -> Unit
                        }
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    cancelTimers()
                    true
                }

                else -> false
            }
        }

        return container
    }

    private fun cancelTimers() {
        activeRepeatRunnable?.let { handler.removeCallbacks(it) }
        activeRepeatRunnable = null
        activeLongPressRunnable?.let { handler.removeCallbacks(it) }
        activeLongPressRunnable = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelTimers()
    }

    private fun vibrateLight() {
        if (!Prefs.isHapticEnabled(context)) return
        vibrateMs(10L, 60)
    }

    private fun vibrateMedium() {
        if (!Prefs.isHapticEnabled(context)) return
        vibrateMs(22L, 120)
    }

    @Suppress("DEPRECATION")
    private fun vibrateMs(ms: Long, amplitude: Int) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(ms, amplitude))
        } catch (_: Exception) {
            // Ignore devices without vibrator permissions or hardware
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
}
