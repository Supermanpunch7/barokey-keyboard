package com.barokey.keyboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import android.widget.HorizontalScrollView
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
    fun onSuggestionClick(text: String)
    fun onSuggestionForget(text: String)
    fun onSaveCurrentTextAsBookmark(): Boolean
    fun onOpenBookmarkManagerClick()
    fun onCaptureClick()
    fun jamoExpectation(): JamoExpectation
    fun composingText(): String
}

enum class ShiftState {
    OFF,
    ONCE,
    LOCKED
}

class BaroKeyKeyboardView(
    context: Context,
    private val listener: KeyboardListener
) : LinearLayout(context), KeyPressTracker.Host {

    private class KeyHolder(val spec: KeySpec, val container: View, val label: TextView) {
        var pressedAt = 0L
        val clearPressed = Runnable { container.isPressed = false }
    }

    private val tracker = KeyPressTracker(this)
    private var grid: KeyGrid? = null
    private var holders: List<List<KeyHolder>> = emptyList()

    private val handler = Handler(Looper.getMainLooper())
    private var currentMode: KeyboardMode = KeyboardMode.KOREAN
    private var shiftState: ShiftState = ShiftState.OFF
    private var enterLabel: String = "↵"
    private var isBookmarksOpen: Boolean = false

    private val toolbarCorrectBtn: TextView
    private val toolbarStatusText: TextView
    private val suggestionScroll: HorizontalScrollView
    private val suggestionRow: LinearLayout
    private var shownSuggestions: List<String> = emptyList()
    private var noticeUntilMs = 0L
    private var pendingIdle: Runnable? = null
    private val toolbarUndoBtn: TextView
    private val toolbarCaptureBtn: ImageView
    private val toolbarBookmarkBtn: ImageView
    private val toolbarSettingsBtn: ImageView
    private val keysContainer: KeysSurface
    private val bookmarksContainer: LinearLayout
    private val bookmarkListContainer: LinearLayout
    private val bookmarkCountBadge: TextView

    private var activeRepeatRunnable: Runnable? = null
    private var activeLongPressRunnable: Runnable? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(ContextCompat.getColor(context, R.color.kb_bg))
        // Side and bottom padding belong to the key area, so touches there still count
        setPadding(0, dp(4), 0, 0)

        // --- Top AI Toolbar ---
        val toolbar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.kb_toolbar_bg))
            setPadding(dp(8), dp(6), dp(6), dp(6))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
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

        // Takes the place of the status text while there are replies to offer
        suggestionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        suggestionScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            visibility = View.GONE
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(4)
            }
            addView(suggestionRow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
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

        toolbarCaptureBtn = ImageView(context).apply {
            setImageResource(R.drawable.ic_capture_simple)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "화면 캡처"
            setPadding(dp(7), dp(7), dp(7), dp(7))
            background = ContextCompat.getDrawable(context, R.drawable.bg_icon_simple)
            layoutParams = LayoutParams(dp(34), dp(34)).apply {
                marginEnd = dp(2)
            }
            setOnClickListener {
                vibrateLight()
                listener.onCaptureClick()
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
        toolbar.addView(suggestionScroll)
        toolbar.addView(toolbarUndoBtn)
        toolbar.addView(toolbarCaptureBtn)
        toolbar.addView(toolbarBookmarkBtn)
        toolbar.addView(toolbarSettingsBtn)
        addView(toolbar)

        // --- Keys Container ---
        keysContainer = KeysSurface(context).apply {
            orientation = VERTICAL
            setPadding(dp(3), 0, dp(3), dp(10))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        addView(keysContainer)

        // --- Bookmarks Panel Container (replaces keysContainer cleanly with same height) ---
        bookmarksContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
            setPadding(dp(9), dp(2), dp(9), dp(12))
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
        return dp((rowHeightDp + 6) * 4 + 10)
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
        val modeChanged = mode != currentMode
        currentMode = mode
        shiftState = shift
        enterLabel = enterActionLabel
        // Shift only relabels: rebuilding the keys here would drop a finger already on one
        if (modeChanged) renderKeys() else refreshLabels()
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

    /** A message that stays readable for [holdMs] before suggestions may replace it. */
    fun showStatus(
        message: String,
        colorRes: Int = R.color.kb_key_hint,
        clickableToSettings: Boolean = false,
        holdMs: Long = NOTICE_MS
    ) {
        cancelPendingIdle()
        noticeUntilMs = SystemClock.uptimeMillis() + holdMs
        shownSuggestions = emptyList()
        suggestionScroll.visibility = View.GONE
        toolbarStatusText.visibility = View.VISIBLE
        toolbarStatusText.text = message
        toolbarStatusText.setTextColor(ContextCompat.getColor(context, colorRes))
        if (clickableToSettings) {
            toolbarStatusText.setOnClickListener { listener.onOpenSettingsClick() }
        } else {
            toolbarStatusText.setOnClickListener(null)
            toolbarStatusText.isClickable = false
        }
    }

    /** Shows what belongs in the toolbar when nothing special happens, after any notice was read. */
    fun showIdle(show: () -> Unit) {
        cancelPendingIdle()
        val wait = noticeUntilMs - SystemClock.uptimeMillis()
        if (wait <= 0) {
            show()
        } else {
            pendingIdle = Runnable { show() }.also { handler.postDelayed(it, wait) }
        }
    }

    private fun cancelPendingIdle() {
        pendingIdle?.let { handler.removeCallbacks(it) }
        pendingIdle = null
    }

    fun showSuggestions(items: List<String>) {
        if (items == shownSuggestions) return
        shownSuggestions = items
        suggestionRow.removeAllViews()
        items.forEach { reply ->
            val chip = TextView(context).apply {
                text = reply
                textSize = 13f
                maxLines = 1
                maxWidth = dp(200)
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.kb_key_text))
                background = ContextCompat.getDrawable(context, R.drawable.bg_pill_btn)
                setPadding(dp(11), dp(5), dp(11), dp(5))
                setOnClickListener {
                    vibrateLight()
                    listener.onSuggestionClick(reply)
                }
                setOnLongClickListener {
                    vibrateMedium()
                    listener.onSuggestionForget(reply)
                    true
                }
            }
            suggestionRow.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(5)
            })
        }
        suggestionScroll.scrollTo(0, 0)
        toolbarStatusText.visibility = View.GONE
        suggestionScroll.visibility = View.VISIBLE
    }

    fun setUndoVisible(visible: Boolean) {
        toolbarUndoBtn.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun cancelTouches() = tracker.cancel()

    private fun renderKeys() {
        keysContainer.removeAllViews()

        val rows = KeyboardLayouts.rowsFor(currentMode)
        val rowHeightDp = if (Prefs.isLargeHeight(context)) 56 else 50
        val keyMarginH = dp(2)
        val rowMarginV = dp(3)

        grid = null
        holders = rows.map { rowKeys ->
            val rowLayout = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(rowHeightDp)).apply {
                    topMargin = rowMarginV
                    bottomMargin = rowMarginV
                    // No side indent: every row (including the 9-key middle row)
                    // stretches full width, keys widen to fill it.
                }
            }

            val rowHolders = rowKeys.map { spec ->
                val holder = createKey(spec)
                val lp = LayoutParams(0, LayoutParams.MATCH_PARENT, spec.weight).apply {
                    marginStart = keyMarginH
                    marginEnd = keyMarginH
                }
                rowLayout.addView(holder.container, lp)
                holder
            }

            keysContainer.addView(rowLayout)
            rowHolders
        }
        refreshLabels()
    }

    private fun createKey(spec: KeySpec): KeyHolder {
        val container = FrameLayout(context)
        val label = TextView(context).apply {
            gravity = Gravity.CENTER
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
        container.addView(label)

        if (!spec.hint.isNullOrEmpty()) {
            val hintText = TextView(context).apply {
                text = spec.hint
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(keyTextColors(ContextCompat.getColor(context, R.color.kb_key_hint)))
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

        container.background = ContextCompat.getDrawable(
            context,
            when (spec.action) {
                KeyAction.ENTER -> R.drawable.bg_key_enter
                KeyAction.CHAR, KeyAction.SPACE -> R.drawable.bg_key_normal
                else -> R.drawable.bg_key_special
            }
        )
        return KeyHolder(spec, container, label)
    }

    /** Dark text while pressed, to stay readable on the bright pressed background. */
    private fun keyTextColors(normal: Int) = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()),
        intArrayOf(ContextCompat.getColor(context, R.color.kb_key_text_pressed), normal)
    )

    private fun refreshLabels() {
        val isShifted = shiftState != ShiftState.OFF
        holders.forEach { row ->
            row.forEach { holder ->
                val spec = holder.spec
                holder.label.text = when (spec.action) {
                    KeyAction.ENTER -> enterLabel
                    KeyAction.SHIFT -> when (shiftState) {
                        ShiftState.LOCKED -> "⇪"
                        ShiftState.ONCE -> "⬆"
                        ShiftState.OFF -> "⇧"
                    }
                    else -> if (isShifted) spec.shiftLabel else spec.label
                }
                holder.label.setTextColor(
                    keyTextColors(when {
                        spec.action == KeyAction.ENTER -> Color.WHITE
                        spec.action == KeyAction.SHIFT && isShifted ->
                            ContextCompat.getColor(context, R.color.kb_accent)
                        spec.action == KeyAction.SPACE -> ContextCompat.getColor(context, R.color.kb_key_hint)
                        else -> ContextCompat.getColor(context, R.color.kb_key_text)
                    })
                )
                holder.label.setTextSize(
                    TypedValue.COMPLEX_UNIT_SP,
                    when (spec.action) {
                        KeyAction.SPACE -> 13f
                        KeyAction.MODE_SYMBOLS, KeyAction.MODE_SYMBOLS_PAGE, KeyAction.MODE_LANG -> 13f
                        KeyAction.ENTER -> if (enterLabel.length > 1) 14f else 20f
                        KeyAction.SHIFT, KeyAction.BACKSPACE -> 19f
                        KeyAction.CHAR -> 20f
                    }
                )
                if (spec.action == KeyAction.SHIFT) {
                    holder.container.background = ContextCompat.getDrawable(
                        context,
                        if (isShifted) R.drawable.bg_key_shift_active else R.drawable.bg_key_special
                    )
                }
            }
        }
    }

    /** One touch surface for the whole key area, instead of one listener per key. */
    private inner class KeysSurface(context: Context) : LinearLayout(context) {

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val index = event.actionIndex
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val x = event.getX(index)
                    val y = event.getY(index)
                    tracker.down(event.getPointerId(index)) {
                        currentGrid().hit(x, y, listener.jamoExpectation(), listener.composingText())
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> tracker.up(event.getPointerId(index))
                MotionEvent.ACTION_CANCEL -> tracker.cancel()
            }
            return true
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            grid = null
        }
    }

    private fun currentGrid(): KeyGrid = grid ?: KeyGrid(
        rows = holders.map { row -> row.map { it.spec } },
        left = keysContainer.paddingLeft.toFloat(),
        top = keysContainer.paddingTop.toFloat(),
        width = (keysContainer.width - keysContainer.paddingLeft - keysContainer.paddingRight).toFloat(),
        rowPitch = (dp(if (Prefs.isLargeHeight(context)) 56 else 50) + 2 * dp(3)).toFloat(),
        keyMargin = dp(2).toFloat()
    ).also { grid = it }

    // --- KeyPressTracker.Host ---

    override fun onPressed(hit: KeyGrid.Hit) {
        vibrateLight()
        holderOf(hit)?.let {
            handler.removeCallbacks(it.clearPressed)
            it.pressedAt = SystemClock.uptimeMillis()
            it.container.isPressed = true
        }
    }

    override fun onReleased(hit: KeyGrid.Hit) {
        // Keep the highlight up briefly so even a very quick tap is visible
        holderOf(hit)?.let { handler.postAtTime(it.clearPressed, it.pressedAt + MIN_PRESSED_MS) }
    }

    private fun holderOf(hit: KeyGrid.Hit): KeyHolder? =
        holders.getOrNull(hit.row)?.getOrNull(hit.col)?.takeIf { it.spec === hit.key }

    override fun onImmediate(key: KeySpec) {
        if (key.action == KeyAction.SHIFT) listener.onShiftClick() else listener.onBackspace()
    }

    override fun onTap(key: KeySpec) {
        when (key.action) {
            KeyAction.CHAR ->
                listener.onKeyChar(if (shiftState != ShiftState.OFF) key.shiftOutput else key.output, false)
            KeyAction.SPACE -> listener.onSpace()
            KeyAction.ENTER -> listener.onEnter()
            KeyAction.MODE_LANG -> listener.onToggleLanguage()
            KeyAction.MODE_SYMBOLS -> listener.onToggleSymbols()
            KeyAction.MODE_SYMBOLS_PAGE -> listener.onToggleSymbolsPage()
            KeyAction.SHIFT, KeyAction.BACKSPACE -> Unit
        }
    }

    override fun onLongPress(key: KeySpec) {
        vibrateMedium()
        key.longPressOutput?.let { listener.onKeyChar(it, true) }
    }

    override fun startTimers(key: KeySpec) {
        if (key.action == KeyAction.BACKSPACE) {
            val repeat = object : Runnable {
                override fun run() {
                    vibrateLight()
                    listener.onBackspace()
                    handler.postDelayed(this, 60L)
                }
            }
            activeRepeatRunnable = repeat
            handler.postDelayed(repeat, 380L)
        } else if (key.longPressOutput != null) {
            val longPress = Runnable { tracker.longPressTimeout() }
            activeLongPressRunnable = longPress
            handler.postDelayed(longPress, LONG_PRESS_MS)
        }
    }

    override fun stopTimers() = cancelTimers()

    private fun cancelTimers() {
        activeRepeatRunnable?.let { handler.removeCallbacks(it) }
        activeRepeatRunnable = null
        activeLongPressRunnable?.let { handler.removeCallbacks(it) }
        activeLongPressRunnable = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        tracker.cancel()
        cancelPendingIdle()
        cancelTimers()
    }

    private fun vibrateLight() {
        if (!Prefs.isHapticEnabled(context)) return
        vibrateMs(13L, 105)
    }

    private fun vibrateMedium() {
        if (!Prefs.isHapticEnabled(context)) return
        vibrateMs(25L, 165)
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

    private companion object {
        // A slightly slow tap must not turn into a number
        const val LONG_PRESS_MS = 430L
        const val MIN_PRESSED_MS = 90L
        const val NOTICE_MS = 1500L
    }
}
