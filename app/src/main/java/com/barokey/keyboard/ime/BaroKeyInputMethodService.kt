package com.barokey.keyboard.ime

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import com.barokey.keyboard.BuildConfig
import com.barokey.keyboard.MainActivity
import com.barokey.keyboard.R
import com.barokey.keyboard.ai.CorrectionResult
import com.barokey.keyboard.ai.GeminiCorrector
import com.barokey.keyboard.ai.TextSegmenter
import com.barokey.keyboard.data.Prefs
import com.barokey.keyboard.data.TriggerMode
import com.barokey.keyboard.update.UpdateCheckResult
import com.barokey.keyboard.update.UpdateChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * BaroKey Android InputMethodService.
 *
 * Combines a native Korean 2-Beolsik + English QWERTY keyboard with
 * real-time Gemini AI automatic typo & spacing replacement.
 */
class BaroKeyInputMethodService : InputMethodService(), KeyboardListener {

    private val automata = HangulAutomata()
    private val corrector = GeminiCorrector()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var keyboardView: BaroKeyKeyboardView? = null
    private var currentMode: KeyboardMode = KeyboardMode.KOREAN
    private var lastAlphaMode: KeyboardMode = KeyboardMode.KOREAN
    private var shiftState: ShiftState = ShiftState.OFF
    private var lastShiftClickMs: Long = 0L

    private var isSensitiveField: Boolean = false
    private var activeCorrectionJob: Job? = null
    private var pendingDebounceRunnable: Runnable? = null

    // Prevents re-correcting the exact same segment repeatedly
    private var lastCheckedSegment: String = ""
    // Enables 1-tap Undo of the most recent automatic/manual AI replacement
    private data class UndoEntry(val original: String, val replaced: String)
    private var lastUndoEntry: UndoEntry? = null

    override fun onCreateInputView(): View {
        val view = BaroKeyKeyboardView(this, this)
        keyboardView = view
        syncUiState()
        refreshIdleBanner()
        return view
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        automata.reset()
        cancelPendingCorrection()
        lastCheckedSegment = ""
        clearUndo()
        isSensitiveField = isPasswordOrSensitive(attribute)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        isSensitiveField = isPasswordOrSensitive(info)
        if (!restarting) {
            keyboardView?.setBookmarksVisible(false)
        }
        keyboardView?.refreshDimensions()
        keyboardView?.updateAutoCorrectBadge(Prefs.isAutoCorrectEnabled(this))
        syncUiState(resolveEnterLabel(info))
        refreshIdleBanner()
        maybeCheckForUpdatesInBackground()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        commitComposingInternal()
        cancelPendingCorrection()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd
        )
        // If the user manually tapped elsewhere in the text field, finalize composing cleanly
        if (automata.isComposing && (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            automata.reset()
            currentInputConnection?.finishComposingText()
        }
    }

    override fun onDestroy() {
        cancelPendingCorrection()
        serviceScope.cancel()
        super.onDestroy()
    }

    // --- KeyboardListener implementation ---

    override fun onKeyChar(text: String, isLongPress: Boolean) {
        val ic = currentInputConnection ?: return
        clearUndo()

        if (!isLongPress && currentMode == KeyboardMode.KOREAN && text.length == 1 && HangulAutomata.isHangulJamo(text[0])) {
            val result = automata.inputJamo(text[0])
            ic.beginBatchEdit()
            if (result.committed.isNotEmpty()) {
                ic.commitText(result.committed, 1)
            }
            if (result.composing.isNotEmpty()) {
                ic.setComposingText(result.composing, 1)
            } else {
                ic.finishComposingText()
            }
            ic.endBatchEdit()
        } else {
            ic.beginBatchEdit()
            commitComposingInternal()
            ic.commitText(text, 1)
            ic.endBatchEdit()
        }

        if (shiftState == ShiftState.ONCE) {
            shiftState = ShiftState.OFF
            syncUiState()
        }

        val isPunct = text.length == 1 && text[0] in charArrayOf('.', '?', '!', ',')
        if (isPunct) {
            scheduleAutoCorrection(immediate = true, triggeredBySpace = false)
        } else {
            schedulePauseAutoCorrection()
        }
    }

    override fun onShiftClick() {
        val now = System.currentTimeMillis()
        shiftState = when (shiftState) {
            ShiftState.OFF -> ShiftState.ONCE
            ShiftState.ONCE -> {
                if (currentMode == KeyboardMode.ENGLISH && now - lastShiftClickMs < 350L) {
                    ShiftState.LOCKED
                } else {
                    ShiftState.OFF
                }
            }
            ShiftState.LOCKED -> ShiftState.OFF
        }
        lastShiftClickMs = now
        syncUiState()
    }

    override fun onBackspace() {
        val ic = currentInputConnection ?: return
        cancelPendingCorrection()

        if (automata.isComposing) {
            val (_, nextComposing) = automata.backspace()
            if (nextComposing.isNotEmpty()) {
                ic.setComposingText(nextComposing, 1)
            } else {
                ic.setComposingText("", 1)
                ic.finishComposingText()
            }
            return
        }

        // Delete selection if any, otherwise delete 1 character (handling surrogate pairs)
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
            val deleteCount = if (before.length == 2 && Character.isSurrogatePair(before[0], before[1])) 2 else 1
            ic.deleteSurroundingText(deleteCount, 0)
        }
    }

    override fun onSpace() {
        val ic = currentInputConnection ?: return
        clearUndo()
        ic.beginBatchEdit()
        commitComposingInternal()
        ic.commitText(" ", 1)
        ic.endBatchEdit()

        if (shiftState == ShiftState.ONCE) {
            shiftState = ShiftState.OFF
            syncUiState()
        }

        scheduleAutoCorrection(immediate = false, triggeredBySpace = true)
    }

    override fun onEnter() {
        val ic = currentInputConnection ?: return
        cancelPendingCorrection()
        clearUndo()
        commitComposingInternal()

        val info = currentInputEditorInfo
        val actionId = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        val isMultiLine = (info?.inputType?.and(InputType.TYPE_TEXT_FLAG_MULTI_LINE) ?: 0) != 0

        if (!isMultiLine && actionId != EditorInfo.IME_ACTION_NONE && actionId != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(actionId)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    override fun onToggleLanguage() {
        commitComposingInternal()
        currentMode = if (currentMode == KeyboardMode.KOREAN) {
            KeyboardMode.ENGLISH
        } else {
            KeyboardMode.KOREAN
        }
        lastAlphaMode = currentMode
        shiftState = ShiftState.OFF
        syncUiState()
    }

    override fun onToggleSymbols() {
        commitComposingInternal()
        currentMode = if (currentMode == KeyboardMode.SYMBOLS_1 || currentMode == KeyboardMode.SYMBOLS_2) {
            lastAlphaMode
        } else {
            lastAlphaMode = currentMode
            KeyboardMode.SYMBOLS_1
        }
        shiftState = ShiftState.OFF
        syncUiState()
    }

    override fun onToggleSymbolsPage() {
        currentMode = if (currentMode == KeyboardMode.SYMBOLS_1) {
            KeyboardMode.SYMBOLS_2
        } else {
            KeyboardMode.SYMBOLS_1
        }
        syncUiState()
    }

    override fun onToggleAutoCorrect() {
        val next = !Prefs.isAutoCorrectEnabled(this)
        Prefs.setAutoCorrectEnabled(this, next)
        keyboardView?.updateAutoCorrectBadge(next)
        if (!next) {
            cancelPendingCorrection()
            keyboardView?.showStatus("AUTO 꺼짐 · 길게 눌러 다시 켜기", R.color.kb_key_hint)
        } else {
            keyboardView?.showStatus("✨ AUTO 자동 교정 켜짐", R.color.kb_accent)
        }
    }

    override fun onManualCorrectClick() {
        if (isSensitiveField) {
            keyboardView?.showStatus("🔒 비밀번호 입력칸에서는 교정하지 않습니다", R.color.kb_warn)
            return
        }
        val apiKey = Prefs.getApiKey(this)
        if (apiKey.isBlank()) {
            keyboardView?.showStatus("⚙️ 먼저 Gemini API 키를 입력해주세요 →", R.color.kb_warn, clickableToSettings = true)
            onOpenSettingsClick()
            return
        }
        commitComposingInternal()
        cancelPendingCorrection()
        lastCheckedSegment = "" // Force re-check
        runAiCorrection(forceManual = true)
    }

    override fun onUndoClick() {
        val entry = lastUndoEntry ?: return
        val ic = currentInputConnection ?: return

        val composingBackup = if (automata.isComposing) automata.currentComposingText() else ""
        ic.beginBatchEdit()
        if (composingBackup.isNotEmpty()) {
            ic.setComposingText("", 1)
        }
        val before = ic.getTextBeforeCursor(entry.replaced.length + 10, 0)?.toString().orEmpty()
        var undone = false
        if (before.endsWith(entry.replaced)) {
            ic.deleteSurroundingText(entry.replaced.length, 0)
            ic.commitText(entry.original, 1)
            undone = true
        }
        if (composingBackup.isNotEmpty()) {
            ic.setComposingText(composingBackup, 1)
        }
        ic.endBatchEdit()

        if (undone) {
            // Remember original so auto-correct doesn't immediately re-overwrite user's undo
            lastCheckedSegment = entry.original.trim()
            clearUndo()
            keyboardView?.showStatus("↩ 원문으로 되돌렸습니다", R.color.kb_key_hint)
        } else {
            clearUndo()
        }
    }

    override fun onOpenSettingsClick() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    override fun onBookmarkInsert(text: String) {
        val ic = currentInputConnection ?: return
        cancelPendingCorrection()
        clearUndo()
        ic.beginBatchEdit()
        commitComposingInternal()
        ic.commitText(text, 1)
        ic.endBatchEdit()
        lastCheckedSegment = text.trim()
        keyboardView?.showStatus("✓ 북마크 입력됨", R.color.kb_success)
    }

    override fun onSaveCurrentTextAsBookmark(): Boolean {
        val ic = currentInputConnection ?: return false
        commitComposingInternal()
        val selected = ic.getSelectedText(0)?.toString()?.trim().orEmpty()
        val candidate = if (selected.isNotEmpty()) {
            selected
        } else {
            val before = ic.getTextBeforeCursor(500, 0)?.toString().orEmpty()
            val after = ic.getTextAfterCursor(200, 0)?.toString().orEmpty()
            (before + after).trim()
        }

        if (candidate.isEmpty()) {
            keyboardView?.showStatus("저장할 글이 없습니다 · 추가/편집을 눌러주세요", R.color.kb_warn)
            return false
        }

        val saved = Prefs.addBookmark(this, candidate)
        if (saved) {
            keyboardView?.showStatus("✓ 현재 글을 북마크에 저장했습니다", R.color.kb_success)
        }
        return saved
    }

    override fun onOpenBookmarkManagerClick() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(MainActivity.EXTRA_FOCUS_BOOKMARKS, true)
        }
        startActivity(intent)
    }

    // --- Real-time Auto-Correction Pipeline ---

    private fun scheduleAutoCorrection(immediate: Boolean, triggeredBySpace: Boolean) {
        if (isSensitiveField) return
        if (!Prefs.isAutoCorrectEnabled(this)) return

        val triggerMode = Prefs.getTriggerMode(this)
        if (triggerMode == TriggerMode.MANUAL_ONLY) return
        if (triggeredBySpace && triggerMode == TriggerMode.PUNCTUATION_AND_PAUSE) {
            schedulePauseAutoCorrection()
            return
        }

        if (Prefs.getApiKey(this).isBlank()) {
            refreshIdleBanner()
            return
        }

        pendingDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
        val delayMs = if (immediate) 80L else 180L
        val runnable = Runnable { runAiCorrection(forceManual = false) }
        pendingDebounceRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun schedulePauseAutoCorrection() {
        if (isSensitiveField) return
        if (!Prefs.isAutoCorrectEnabled(this)) return
        if (Prefs.getTriggerMode(this) == TriggerMode.MANUAL_ONLY) return
        if (Prefs.getApiKey(this).isBlank()) return

        pendingDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
        val pauseMs = Prefs.getPauseDelayMs(this)
        val runnable = Runnable {
            // On typing pause, commit any open Hangul syllable before checking the full sentence
            commitComposingInternal()
            runAiCorrection(forceManual = false)
        }
        pendingDebounceRunnable = runnable
        mainHandler.postDelayed(runnable, pauseMs)
    }

    private fun runAiCorrection(forceManual: Boolean) {
        if (currentInputConnection == null) return
        val apiKey = Prefs.getApiKey(this)
        if (apiKey.isBlank()) {
            refreshIdleBanner()
            return
        }

        // Snapshot committed text before cursor (do not include active composing jamo)
        val rawBefore = readCommittedTextBeforeCursor(220)
        val targetSegment = TextSegmenter.extractActiveSegment(rawBefore) ?: run {
            if (forceManual) {
                keyboardView?.showStatus("교정할 문장이 없습니다", R.color.kb_key_hint)
            }
            return
        }

        if (!forceManual && targetSegment.trim() == lastCheckedSegment) {
            return
        }

        lastCheckedSegment = targetSegment.trim()
        activeCorrectionJob?.cancel()

        val model = Prefs.getModel(this)
        val style = Prefs.getCorrectionStyle(this)

        keyboardView?.showStatus("✨ AI 교정 중...", R.color.kb_accent)

        activeCorrectionJob = serviceScope.launch {
            val result = corrector.correct(
                apiKey = apiKey,
                model = model,
                inputText = targetSegment,
                style = style
            )

            when (result) {
                is CorrectionResult.Corrected -> {
                    val applied = applySafeReplacement(targetSegment, result.text)
                    if (applied) {
                        lastCheckedSegment = result.text.trim()
                        keyboardView?.showStatus(
                            "✓ 자동 교정됨 (${result.latencyMs}ms)",
                            R.color.kb_success
                        )
                    } else {
                        refreshIdleBanner()
                    }
                }
                is CorrectionResult.Unchanged -> {
                    if (forceManual) {
                        keyboardView?.showStatus("✓ 고칠 오타가 없습니다 (${result.latencyMs}ms)", R.color.kb_success)
                    } else {
                        refreshIdleBanner()
                    }
                }
                is CorrectionResult.Error -> {
                    keyboardView?.showStatus("⚠ ${result.message}", R.color.kb_error)
                }
            }
        }
    }

    /**
     * Atomically replaces [originalTarget] with [correctedTarget] even if the user kept typing
     * new characters or is mid-syllable composing while Gemini was responding.
     */
    private fun applySafeReplacement(originalTarget: String, correctedTarget: String): Boolean {
        val ic = currentInputConnection ?: return false
        val composingBackup = if (automata.isComposing) automata.currentComposingText() else ""

        ic.beginBatchEdit()
        try {
            if (composingBackup.isNotEmpty()) {
                ic.setComposingText("", 1)
            }

            val currentBefore = ic.getTextBeforeCursor(originalTarget.length + 48, 0)?.toString().orEmpty()
            val plan = TextSegmenter.computeSafeReplacement(
                currentBeforeCursor = currentBefore,
                originalTarget = originalTarget,
                correctedTarget = correctedTarget
            )

            val applied = if (plan != null) {
                ic.deleteSurroundingText(plan.deleteLength, 0)
                ic.commitText(plan.replacementText, 1)
                lastUndoEntry = UndoEntry(original = plan.originalTarget, replaced = plan.correctedTarget)
                keyboardView?.setUndoVisible(true)
                true
            } else {
                false
            }

            if (composingBackup.isNotEmpty()) {
                ic.setComposingText(composingBackup, 1)
            }
            return applied
        } finally {
            ic.endBatchEdit()
        }
    }

    /**
     * Reads committed text before cursor excluding the currently composing Hangul syllable.
     */
    private fun readCommittedTextBeforeCursor(maxChars: Int): String {
        val ic = currentInputConnection ?: return ""
        val composing = if (automata.isComposing) automata.currentComposingText() else ""
        val raw = ic.getTextBeforeCursor(maxChars + composing.length, 0)?.toString().orEmpty()
        return if (composing.isNotEmpty() && raw.endsWith(composing)) {
            raw.dropLast(composing.length)
        } else {
            raw
        }
    }

    private fun commitComposingInternal() {
        val flushed = automata.flush()
        if (flushed.isNotEmpty()) {
            currentInputConnection?.commitText(flushed, 1)
        }
    }

    private fun cancelPendingCorrection() {
        pendingDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingDebounceRunnable = null
        activeCorrectionJob?.cancel()
        activeCorrectionJob = null
    }

    private fun clearUndo() {
        lastUndoEntry = null
        keyboardView?.setUndoVisible(false)
    }

    private fun syncUiState(enterLabel: String = resolveEnterLabel(currentInputEditorInfo)) {
        keyboardView?.setKeyboardState(currentMode, shiftState, enterLabel)
    }

    private fun refreshIdleBanner() {
        val view = keyboardView ?: return
        val cachedLatestCode = Prefs.getCachedLatestVersionCode(this)
        val cachedLatestName = Prefs.getCachedLatestVersionName(this)
        when {
            isSensitiveField -> view.showStatus("🔒 비밀번호 입력칸 (교정 중지)", R.color.kb_key_hint)
            Prefs.getApiKey(this).isBlank() -> view.showStatus(
                "탭하여 Gemini API 키 설정 →",
                R.color.kb_warn,
                clickableToSettings = true
            )
            cachedLatestCode > BuildConfig.VERSION_CODE && cachedLatestName.isNotEmpty() -> view.showStatus(
                "⬆ 새 버전 v$cachedLatestName 업데이트 →",
                R.color.kb_accent,
                clickableToSettings = true
            )
            !Prefs.isAutoCorrectEnabled(this) -> view.showStatus(
                "길게 눌러 AUTO 전환",
                R.color.kb_key_hint
            )
            else -> view.showStatus("AUTO 대기 중 · 길게 눌러 해제", R.color.kb_key_hint)
        }
    }

    private fun maybeCheckForUpdatesInBackground() {
        val now = System.currentTimeMillis()
        val lastCheck = Prefs.getLastUpdateCheckMs(this)
        // Check at most once per hour from the keyboard
        if (now - lastCheck < 60 * 60 * 1000L) return
        Prefs.setLastUpdateCheckMs(this, now)

        serviceScope.launch {
            when (val res = UpdateChecker.checkForUpdate(BuildConfig.VERSION_CODE)) {
                is UpdateCheckResult.Available -> {
                    Prefs.setCachedLatestVersion(this@BaroKeyInputMethodService, res.info.versionCode, res.info.versionName)
                    refreshIdleBanner()
                }
                is UpdateCheckResult.UpToDate -> {
                    Prefs.setCachedLatestVersion(this@BaroKeyInputMethodService, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
                }
                is UpdateCheckResult.Error -> Unit
            }
        }
    }

    private fun resolveEnterLabel(info: EditorInfo?): String {
        val isMultiLine = (info?.inputType?.and(InputType.TYPE_TEXT_FLAG_MULTI_LINE) ?: 0) != 0
        if (isMultiLine) return "↵"
        return when (info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)) {
            EditorInfo.IME_ACTION_SEARCH -> "검색"
            EditorInfo.IME_ACTION_SEND -> "전송"
            EditorInfo.IME_ACTION_GO -> "이동"
            EditorInfo.IME_ACTION_NEXT -> "다음"
            EditorInfo.IME_ACTION_DONE -> "완료"
            else -> "↵"
        }
    }

    private fun isPasswordOrSensitive(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputType = info.inputType
        val klass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION

        if (klass == InputType.TYPE_CLASS_NUMBER || klass == InputType.TYPE_CLASS_PHONE) {
            return true
        }
        if (klass == InputType.TYPE_CLASS_TEXT) {
            return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_URI
        }
        return false
    }
}
