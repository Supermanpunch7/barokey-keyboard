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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
    fun onBookmarkInsert(text: String)
    fun onSaveCurrentTextAsBookmark(): Boolean
    fun onOpenBookmarkManagerClick()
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
    private var isBookmarksOpen: Boolean = false

    private val toolbarCorrectBtn: TextView
    private val toolbarStatusText: TextView
    private val toolbarUndoBtn: TextView
    private val toolbarBookmarkBtn: ImageView
    private val toolbarSettingsBtn: ImageView
    private val keysContainer: LinearLayout
    private val bookmarksContainer: LinearLayout
    private val bookmarkListContainer: LinearLayout
    private val bookmarkCountBadge: TextView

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
            setPadding(dp(8), dp(6), dp(6), dp(6))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply {
                bottomMargin = dp(4)
            }
        }

        toolbarCorrectBtn = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(5), dp(11), dp(5))
            background = ContextCompat.getDrawable(context, R.drawable.bg_pill_btn)
            setOnClickListener {
                vibrateLight()
                listener.onManualCorrectClick()
            }
            setOnLongClickListener {
                vibrateMedium()
                listener.onToggleAutoCorrect()
                true
            }
        }

        toolbarStatusText = TextView(context).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.kb_key_hint))
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), 0, dp(6), 0)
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
                marginEnd = dp(4)
            }
            setOnClickListener {
                vibrateLight()
                listener.onUndoClick()
            }
        }

        toolbarBookmarkBtn = ImageView(context).apply {
            setImageResource(R.drawable.ic_bookmark_simple)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "북마크"
            setPadding(dp(7), dp(7), dp(7), dp(7))
            background = ContextCompat.getDrawable(context, R.drawable.bg_icon_simple)
            layoutParams = LayoutParams(dp(34), dp(34)).apply {
                marginEnd = dp(2)
            }
            setOnClickListener {
                vibrateLight()
                setBookmarksVisible(!isBookmarksOpen)
            }
        }

        toolbarSettingsBtn = ImageView(context).apply {
            setImageResource(R.drawable.ic_settings_simple)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "설정"
            setPadding(dp(7), dp(7), dp(7), dp(7))
            background = ContextCompat.getDrawable(context, R.drawable.bg_icon_simple)
            layoutParams = LayoutParams(dp(34), dp(34))
            setOnClickListener {
                vibrateLight()
                listener.onOpenSettingsClick()
            }
        }

        toolbar.addView(toolbarCorrectBtn)
        toolbar.addView(toolbarStatusText)
        toolbar.addView(toolbarUndoBtn)
        toolbar.addView(toolbarBookmarkBtn)
        toolbar.addView(toolbarSettingsBtn)
        addView(toolbar)

        // --- Keys Container ---
        keysContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        addView(keysContainer)

        // --- Bookmarks Panel Container (replaces keysContainer cleanly with same height) ---
        bookmarksContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
            setPadding(dp(6), dp(2), dp(6), dp(2))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, computePanelHeightPx())
        }

        val bookmarkHeader = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(8))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        val bookmarkTitle = TextView(context).apply {
            text = "북마크 문구"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.kb_key_text))
        }

        bookmarkCountBadge = TextView(context).apply {
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(context, R.color.kb_key_hint))
            setPadding(dp(6), 0, 0, 0)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        val saveCurrentBtn = TextView(context).apply {
            text = "+ 현재글"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.kb_accent))
            background = ContextCompat.getDrawable(context, R.drawable.bg_pill_btn)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                vibrateLight()
                if (listener.onSaveCurrentTextAsBookmark()) {
                    renderBookmarks()
                }
            }
        }

        val editBookmarksBtn = TextView(context).apply {
            text = "추가/편집"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.kb_key_text))
            background = ContextCompat.getDrawable(context, R.drawable.bg_pill_btn)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                vibrateLight()
                listener.onOpenBookmarkManagerClick()
            }
        }

        val closeBookmarksBtn = TextView(context).apply {
            text = "키보드"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.kb_key_hint))
            background = ContextCompat.getDrawable(context, R.drawable.bg_pill_btn)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener {
                vibrateLight()
                setBookmarksVisible(false)
            }
        }

        bookmarkHeader.addView(bookmarkTitle)
        bookmarkHeader.addView(bookmarkCountBadge)
        bookmarkHeader.addView(saveCurrentBtn)
        bookmarkHeader.addView(editBookmarksBtn)
        bookmarkHeader.addView(closeBookmarksBtn)
        bookmarksContainer.addView(bookmarkHeader)

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        bookmarkListContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        scrollView.addView(bookmarkListContainer)
        bookmarksContainer.addView(scrollView)
        addView(bookmarksContainer)

        renderKeys()
        updateAutoCorrectBadge(Prefs.isAutoCorrectEnabled(context))
    }

    private fun computePanelHeightPx(): Int {
        val rowHeightDp = if (Prefs.isLargeHeight(context)) 56 else 50
        return dp((rowHeightDp + 6) * 4)
    }

    fun setBookmarksVisible(visible: Boolean) {
        isBookmarksOpen = visible
        toolbarBookmarkBtn.setImageResource(
            if (visible) R.drawable.ic_bookmark_active else R.drawable.ic_bookmark_simple
        )
        if (visible) {
            bookmarksContainer.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, computePanelHeightPx())
            renderBookmarks()
            keysContainer.visibility = View.GONE
            bookmarksContainer.visibility = View.VISIBLE
        } else {
            bookmarksContainer.visibility = View.GONE
            keysContainer.visibility = View.VISIBLE
        }
    }

    fun renderBookmarks() {
        bookmarkListContainer.removeAllViews()
        val items = Prefs.getBookmarks(context)
        bookmarkCountBadge.text = if (items.isNotEmpty()) "${items.size}" else ""

        if (items.isEmpty()) {
            val emptyBox = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(26), dp(16), dp(16))
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            }

            val emptyMsg = TextView(context).apply {
                text = "저장된 북마크 문구가 없습니다.\n자주 쓰는 문구를 등록해 탭 한 번으로 입력하세요."
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.kb_key_hint))
            }

            val addBtn = TextView(context).apply {
                text = "+ 문구 추가하기"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = ContextCompat.getDrawable(context, R.drawable.bg_key_enter)
                setPadding(dp(16), dp(9), dp(16), dp(9))
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(12)
                }
                setOnClickListener {
                    vibrateLight()
                    listener.onOpenBookmarkManagerClick()
                }
            }

            emptyBox.addView(emptyMsg)
            emptyBox.addView(addBtn)
            bookmarkListContainer.addView(emptyBox)
            return
        }

        items.forEach { phrase ->
            val card = TextView(context).apply {
                text = phrase
                textSize = 13.5f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(context, R.color.kb_key_text))
                background = ContextCompat.getDrawable(context, R.drawable.bg_bookmark_item)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
                setOnClickListener {
                    vibrateLight()
                    listener.onBookmarkInsert(phrase)
                    setBookmarksVisible(false)
                }
            }
            bookmarkListContainer.addView(card)
        }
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
        if (isBookmarksOpen) {
            bookmarksContainer.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, computePanelHeightPx())
            renderBookmarks()
        }
    }

    fun updateAutoCorrectBadge(enabled: Boolean) {
        if (enabled) {
            toolbarCorrectBtn.text = "✨ AUTO"
            toolbarCorrectBtn.setTextColor(ContextCompat.getColor(context, R.color.kb_accent))
            toolbarCorrectBtn.background = ContextCompat.getDrawable(context, R.drawable.bg_pill_auto_active)
        } else {
            toolbarCorrectBtn.text = "✨ 교정"
            toolbarCorrectBtn.setTextColor(ContextCompat.getColor(context, R.color.kb_key_text))
            toolbarCorrectBtn.background = ContextCompat.getDrawable(context, R.drawable.bg_pill_btn)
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
