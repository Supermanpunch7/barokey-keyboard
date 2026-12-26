package com.barokey.keyboard.ime

import android.content.ClipDescription
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import com.barokey.keyboard.BuildConfig
import com.barokey.keyboard.MainActivity
import com.barokey.keyboard.R
import com.barokey.keyboard.ai.CorrectionResult
import com.barokey.keyboard.ai.GeminiCorrector
import com.barokey.keyboard.ai.LocalTypoCorrector
import com.barokey.keyboard.ai.TextSegmenter
import com.barokey.keyboard.capture.CapturePermissionActivity
import com.barokey.keyboard.capture.CaptureSession
import com.barokey.keyboard.data.Prefs
import com.barokey.keyboard.data.TriggerMode
import com.barokey.keyboard.reply.ReplyPredictor
import com.barokey.keyboard.reply.ReplyStore
import com.barokey.keyboard.update.UpdateCheckResult
import com.barokey.keyboard.update.UpdateChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.BreakIterator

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
    private var wordRunnable: Runnable? = null
    private var pauseRunnable: Runnable? = null

    /** WORD: a word was just finished. PAUSE: typing stopped. MANUAL: the toolbar button. */
    private enum class Trigger { WORD, PAUSE, MANUAL }

    // Asked for while a correction was running; runs as soon as that one is done
    private var queuedTrigger: Trigger? = null
    private var autoBlockedUntilMs: Long = 0L

    // Text the user restored with undo: automatic correction leaves it alone
    private var restoredText: String = ""
    private var keysSinceUndoOffer: Int = 0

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
        if (!restarting) restoredText = ""
        isSensitiveField = isPasswordOrSensitive(attribute)
        // Some apps restart the field when a message is sent
        if (restarting) learnIfSent() else resetDraft()
        deliverPendingCapture()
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
        readDraft()
        maybeCheckForUpdatesInBackground()
        deliverPendingCapture()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        keyboardView?.cancelTouches()
        commitComposingInternal()
        cancelPendingCorrection()
        mainHandler.removeCallbacks(draftRunnable)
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
        if (newSelStart == 0 && newSelEnd == 0 && oldSelStart == oldSelEnd) learnIfSent()
        scheduleDraftRead()
        if (!automata.isComposing) return
        if (ComposingGuard.isConsistent(newSelStart, newSelEnd, candidatesEnd)) return

        val ic = currentInputConnection ?: return
        val composing = automata.currentComposingText()
        val request = ExtractedTextRequest().apply {
            hintMaxChars = 64
            hintMaxLines = 1
        }
        val actualCursor = ic.getExtractedText(request, 0)
            ?.takeIf { it.selectionEnd >= 0 }
            ?.let { it.startOffset + it.selectionEnd }
        val action = ComposingGuard.decide(
            composing = composing,
            newSelStart = newSelStart,
            newSelEnd = newSelEnd,
            candidatesEnd = candidatesEnd,
            actualCursor = actualCursor,
            textBeforeCursor = ic.getTextBeforeCursor(composing.length, 0)?.toString()
        )
        when (action) {
            ComposingGuard.Action.KEEP -> Unit
            ComposingGuard.Action.REATTACH ->
                ic.setComposingRegion(newSelEnd - composing.length, newSelEnd)
            ComposingGuard.Action.FINISH -> {
                automata.reset()
                ic.finishComposingText()
            }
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
        noteTypedKey()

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
            schedulePauseCorrection()
            scheduleWordCorrection(delayMs = 80L)
            applyLocalFix(text)
        } else {
            schedulePauseCorrection()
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
        draft = "" // A field emptied by deleting was not sent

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
            val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
            if (before.isEmpty()) {
                // Terminals and some web fields expose no text but do handle the key itself
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            } else {
                ic.deleteSurroundingText(lastCharacterLength(before), 0)
            }
        }
    }

    /** Length of the last visible character, so a combined emoji disappears in one press. */
    private fun lastCharacterLength(text: String): Int {
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(text)
        val end = iterator.last()
        val start = iterator.previous()
        return if (start == BreakIterator.DONE) 1 else end - start
    }

    override fun onSpace() {
        val ic = currentInputConnection ?: return
        noteTypedKey()
        ic.beginBatchEdit()
        commitComposingInternal()
        ic.commitText(" ", 1)
        ic.endBatchEdit()

        if (shiftState == ShiftState.ONCE) {
            shiftState = ShiftState.OFF
            syncUiState()
        }

        schedulePauseCorrection()
        if (Prefs.getTriggerMode(this) == TriggerMode.SPACE_AND_PAUSE) {
            scheduleWordCorrection(delayMs = 180L)
            applyLocalFix(" ")
        }
    }

    override fun onEnter() {
        val ic = currentInputConnection ?: return
        cancelPendingCorrection()
        clearUndo()
        readDraft()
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
        cancelPendingCorrection()
        requestCorrection(Trigger.MANUAL)
    }

    override fun onUndoClick() {
        val entry = lastUndoEntry ?: return
        cancelPendingCorrection()
        val undone = replaceBeforeCursor(entry.replaced, entry.original) != null
        clearUndo()
        if (undone) {
            restoredText = entry.original.trim()
            keyboardView?.showStatus("↩ 원문으로 되돌렸습니다", R.color.kb_key_hint)
        } else {
            keyboardView?.showStatus("그 사이 글이 바뀌어 되돌릴 수 없습니다", R.color.kb_key_hint)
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

    private fun isAutoCorrectionAllowed(): Boolean =
        !isSensitiveField &&
            Prefs.isAutoCorrectEnabled(this) &&
            Prefs.getTriggerMode(this) != TriggerMode.MANUAL_ONLY

    private fun scheduleWordCorrection(delayMs: Long) {
        if (!isAutoCorrectionAllowed()) return
        if (Prefs.getApiKey(this).isBlank()) {
            refreshIdleBanner()
            return
        }
        // Kept apart from the pause timer: the next letter must not cancel it
        wordRunnable?.let { mainHandler.removeCallbacks(it) }
        wordRunnable = Runnable { requestCorrection(Trigger.WORD) }.also { mainHandler.postDelayed(it, delayMs) }
    }

    private fun schedulePauseCorrection() {
        // Typing goes on, so a queued check may only look at finished words
        if (queuedTrigger == Trigger.PAUSE) queuedTrigger = Trigger.WORD
        pauseRunnable?.let { mainHandler.removeCallbacks(it) }
        pauseRunnable = null
        if (!isAutoCorrectionAllowed() || Prefs.getApiKey(this).isBlank()) return
        pauseRunnable = Runnable { requestCorrection(Trigger.PAUSE) }
            .also { mainHandler.postDelayed(it, Prefs.getPauseDelayMs(this)) }
    }

    /** Certain misspellings are fixed on the spot, without the network. */
    private fun applyLocalFix(terminator: String) {
        if (!isAutoCorrectionAllowed()) return
        val before = currentInputConnection?.getTextBeforeCursor(40, 0)?.toString() ?: return
        if (!before.endsWith(terminator)) return
        val word = before.dropLast(terminator.length).takeLastWhile { !it.isWhitespace() }
        if (word.isEmpty() || restoredText.endsWith(word)) return
        val fixed = LocalTypoCorrector.fix(word) ?: return
        val plan = replaceBeforeCursor(word + terminator, fixed + terminator) ?: return
        offerUndo(plan)
        keyboardView?.showStatus("✓ $word → $fixed", R.color.kb_success)
    }

    private fun requestCorrection(trigger: Trigger) {
        val ic = currentInputConnection ?: return
        val isManual = trigger == Trigger.MANUAL
        val apiKey = Prefs.getApiKey(this)
        if (apiKey.isBlank()) {
            refreshIdleBanner()
            return
        }
        if (!isManual) {
            if (System.currentTimeMillis() < autoBlockedUntilMs) return
            if (activeCorrectionJob?.isActive == true) {
                queuedTrigger = trigger
                return
            }
            // Editing in the middle of a word: its other half is behind the cursor
            if (ic.getTextAfterCursor(1, 0)?.firstOrNull()?.isLetterOrDigit() == true) return
            if (!ic.getSelectedText(0).isNullOrEmpty()) return
        }

        // The open syllable stays open: closing it here would split the next keystroke off
        val composing = automata.currentComposingText()
        val raw = ic.getTextBeforeCursor(220, 0)?.toString().orEmpty()
        val source = when {
            trigger == Trigger.WORD -> TextSegmenter.dropUnfinishedWord(raw.removeSuffix(composing))
            trigger == Trigger.PAUSE && TextSegmenter.endsMidSyllable(raw) ->
                TextSegmenter.dropUnfinishedWord(raw)
            else -> raw
        }
        var target = TextSegmenter.extractActiveSegment(source)
        if (!isManual && target != null) {
            target = TextSegmenter.extractActiveSegment(TextSegmenter.skipRestored(target, restoredText))
        }
        if (target == null) {
            if (isManual) keyboardView?.showStatus("교정할 문장이 없습니다", R.color.kb_key_hint)
            return
        }
        if (!isManual && target.trim() == lastCheckedSegment) return

        lastCheckedSegment = target.trim()
        keyboardView?.showStatus("✨ AI 교정 중...", R.color.kb_accent, holdMs = 0L)

        activeCorrectionJob = serviceScope.launch {
            val result = corrector.correct(
                apiKey = apiKey,
                model = Prefs.getModel(this@BaroKeyInputMethodService),
                inputText = target,
                style = Prefs.getCorrectionStyle(this@BaroKeyInputMethodService)
            )
            activeCorrectionJob = null
            handleResult(target, result, isManual)
            queuedTrigger?.let {
                queuedTrigger = null
                requestCorrection(it)
            }
        }
    }

    private fun handleResult(target: String, result: CorrectionResult, isManual: Boolean) {
        when (result) {
            is CorrectionResult.Corrected -> {
                val plan = replaceBeforeCursor(target, result.text)
                if (plan != null) {
                    lastCheckedSegment = result.text.trim()
                    offerUndo(plan)
                    keyboardView?.showStatus("✓ 자동 교정됨 (${result.latencyMs}ms)", R.color.kb_success)
                } else {
                    lastCheckedSegment = ""
                    refreshIdleBanner()
                }
            }
            is CorrectionResult.Unchanged -> {
                if (isManual) {
                    keyboardView?.showStatus("✓ 고칠 오타가 없습니다 (${result.latencyMs}ms)", R.color.kb_success)
                } else {
                    refreshIdleBanner()
                }
            }
            is CorrectionResult.Error -> {
                lastCheckedSegment = "" // Try the same text again later
                val waitMs = when (result.httpCode) {
                    429 -> 30_000L
                    401, 403 -> 60_000L
                    else -> 5_000L
                }
                autoBlockedUntilMs = System.currentTimeMillis() + waitMs
                keyboardView?.showStatus("⚠ ${result.message}", R.color.kb_error)
            }
        }
    }

    /**
     * Replaces [from] right before the cursor with [to], even if more was typed after it in the
     * meantime. A syllable being composed stays open. Returns null if the text no longer matches.
     */
    private fun replaceBeforeCursor(from: String, to: String): TextSegmenter.ReplacementPlan? {
        val ic = currentInputConnection ?: return null
        if (!ic.getSelectedText(0).isNullOrEmpty()) return null
        val composing = automata.currentComposingText()
        val raw = ic.getTextBeforeCursor(from.length + 64, 0)?.toString() ?: return null

        if (composing.isNotEmpty() && raw.endsWith(from) && from.endsWith(composing) && to.isNotEmpty()) {
            ic.beginBatchEdit()
            try {
                ic.setComposingText("", 1)
                val staysOpen = automata.load(to.last())
                swapTail(ic, from.dropLast(composing.length), if (staysOpen) to.dropLast(1) else to)
                if (staysOpen) ic.setComposingText(to.takeLast(1), 1) else ic.finishComposingText()
            } finally {
                ic.endBatchEdit()
            }
            return TextSegmenter.ReplacementPlan(from.length, to, from, to)
        }

        val committed = raw.removeSuffix(composing)
        val plan = TextSegmenter.computeSafeReplacement(committed, from, to) ?: return null
        ic.beginBatchEdit()
        try {
            if (composing.isNotEmpty()) ic.setComposingText("", 1)
            swapTail(ic, committed.takeLast(plan.deleteLength), plan.replacementText)
            if (composing.isNotEmpty()) ic.setComposingText(composing, 1)
        } finally {
            ic.endBatchEdit()
        }
        return plan
    }

    /** Touches only the part that differs, which avoids flicker in long sentences. */
    private fun swapTail(ic: InputConnection, old: String, new: String) {
        val keep = TextSegmenter.commonPrefixLength(old, new)
        if (old.length > keep) ic.deleteSurroundingText(old.length - keep, 0)
        if (new.length > keep) ic.commitText(new.substring(keep), 1)
    }

    /** The syllable is already in the editor, so it only needs to be closed, not typed again. */
    private fun commitComposingInternal() {
        if (!automata.isComposing) return
        automata.reset()
        currentInputConnection?.finishComposingText()
    }

    private fun cancelPendingCorrection() {
        wordRunnable?.let { mainHandler.removeCallbacks(it) }
        wordRunnable = null
        pauseRunnable?.let { mainHandler.removeCallbacks(it) }
        pauseRunnable = null
        queuedTrigger = null
        val running = activeCorrectionJob
        activeCorrectionJob = null
        if (running?.isActive == true) {
            running.cancel()
            lastCheckedSegment = ""
            refreshIdleBanner()
        }
    }

    // --- Screen capture ---

    override fun jamoExpectation(): JamoExpectation =
        if (currentMode == KeyboardMode.KOREAN) automata.expectation() else JamoExpectation.NONE

    override fun composingText(): String = automata.currentComposingText()

    override fun onCaptureClick() {
        if (isSensitiveField) {
            keyboardView?.showStatus("🔒 이 입력칸에는 캡처를 첨부할 수 없습니다", R.color.kb_warn)
            return
        }
        val info = currentInputEditorInfo
        cancelPendingCorrection()
        commitComposingInternal()
        CaptureSession.begin(info?.packageName, contentMimeTypes(info))
        startActivity(
            Intent(this, CapturePermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun contentMimeTypes(info: EditorInfo?): List<String> =
        if (info == null) emptyList() else EditorInfoCompat.getContentMimeTypes(info).toList()

    /** Puts a finished sketch into the chat it was started from once its field is focused again. */
    private fun deliverPendingCapture() {
        mainHandler.removeCallbacks(deliverRunnable)
        mainHandler.postDelayed(deliverRunnable, 350L)
    }

    private val deliverRunnable = Runnable {
        val info = currentInputEditorInfo ?: return@Runnable
        val ic = currentInputConnection ?: return@Runnable
        val item = CaptureSession.takePendingFor(info.packageName, contentMimeTypes(info)) ?: return@Runnable
        val attached = try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", item.file)
            val content = InputContentInfoCompat(uri, ClipDescription("바로키 캡처", arrayOf(item.mime)), null)
            InputConnectionCompat.commitContent(
                ic, info, content, InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null
            )
        } catch (_: Exception) {
            false
        }
        if (attached) {
            keyboardView?.showStatus("✓ 캡처를 첨부했습니다", R.color.kb_success)
        } else {
            CaptureSession.setPending(item.file, item.mime)
            keyboardView?.showStatus("⚠ 첨부 실패 · 입력창을 다시 눌러주세요", R.color.kb_error)
        }
    }

    private fun offerUndo(plan: TextSegmenter.ReplacementPlan) {
        lastUndoEntry = UndoEntry(original = plan.originalTarget, replaced = plan.correctedTarget)
        keysSinceUndoOffer = 0
        keyboardView?.setUndoVisible(true)
    }

    /** Undo stays available for a while after typing goes on. */
    private fun noteTypedKey() {
        if (lastUndoEntry != null && ++keysSinceUndoOffer > UNDO_KEEP_KEYS) clearUndo()
    }

    private fun clearUndo() {
        lastUndoEntry = null
        keyboardView?.setUndoVisible(false)
    }

    private fun syncUiState(enterLabel: String = resolveEnterLabel(currentInputEditorInfo)) {
        keyboardView?.setKeyboardState(currentMode, shiftState, enterLabel)
    }

    private fun refreshIdleBanner() {
        keyboardView?.showIdle { showIdleBanner() }
    }

    private fun showIdleBanner() {
        val view = keyboardView ?: return
        val cachedLatestCode = Prefs.getCachedLatestVersionCode(this)
        val cachedLatestName = Prefs.getCachedLatestVersionName(this)
        fun banner(message: String, colorRes: Int, toSettings: Boolean = false) =
            view.showStatus(message, colorRes, clickableToSettings = toSettings, holdMs = 0L)
        when {
            isSensitiveField -> banner("🔒 비밀번호 입력칸 (교정 중지)", R.color.kb_key_hint)
            // Once typing has started, replies matter more than the setup and update hints
            draft.isNotEmpty() && suggestions.isNotEmpty() -> view.showSuggestions(suggestions)
            Prefs.getApiKey(this).isBlank() ->
                banner("탭하여 Gemini API 키 설정 →", R.color.kb_warn, toSettings = true)
            cachedLatestCode > BuildConfig.VERSION_CODE && cachedLatestName.isNotEmpty() ->
                banner("⬆ 새 버전 v$cachedLatestName 업데이트 →", R.color.kb_accent, toSettings = true)
            suggestions.isNotEmpty() -> view.showSuggestions(suggestions)
            !Prefs.isAutoCorrectEnabled(this) -> banner("길게 눌러 AUTO 전환", R.color.kb_key_hint)
            else -> banner("AUTO 대기 중 · 길게 눌러 해제", R.color.kb_key_hint)
        }
    }

    // --- Reply suggestions ---

    // What the field held when typing last paused; a field that then empties was sent
    private var draft: String = ""
    private var suggestions: List<String> = emptyList()
    private val draftRunnable = Runnable { readDraft() }

    private fun areRepliesAllowed(): Boolean {
        val info = currentInputEditorInfo ?: return false
        if (isSensitiveField || !Prefs.isReplySuggestionsEnabled(this)) return false
        if (info.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        // Incognito fields ask not to be learned from
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return false
        // Search boxes and forms are not conversations
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> false
            else -> true
        }
    }

    private fun resetDraft() {
        mainHandler.removeCallbacks(draftRunnable)
        draft = ""
        suggestions = emptyList()
    }

    /** Delayed so that fast typing never waits for the editor. */
    private fun scheduleDraftRead() {
        mainHandler.removeCallbacks(draftRunnable)
        mainHandler.postDelayed(draftRunnable, DRAFT_READ_MS)
    }

    /** Text of the whole field, or null if there is more after the cursor or it can't be read. */
    private fun textUpToCursor(): String? {
        val ic = currentInputConnection ?: return null
        if (!ic.getTextAfterCursor(1, 0).isNullOrEmpty() || !ic.getSelectedText(0).isNullOrEmpty()) return null
        return ic.getTextBeforeCursor(DRAFT_MAX_CHARS, 0)?.toString()
    }

    private fun readDraft() {
        mainHandler.removeCallbacks(draftRunnable)
        val hadSuggestions = suggestions.isNotEmpty()
        val text = if (areRepliesAllowed()) textUpToCursor() else null
        draft = text.orEmpty()
        suggestions = if (text == null) emptyList() else ReplyStore.suggest(this, text)
        if (hadSuggestions || suggestions.isNotEmpty()) refreshIdleBanner()
    }

    private fun learnIfSent() {
        if (draft.isEmpty() || !areRepliesAllowed() || textUpToCursor() != "") return
        ReplyStore.learn(this, draft)
        readDraft()
    }

    override fun onSuggestionClick(text: String) {
        val ic = currentInputConnection ?: return
        val typed = textUpToCursor()
        if (typed == null || !ReplyPredictor.completes(text, typed)) {
            readDraft()
            return
        }
        cancelPendingCorrection()
        clearUndo()
        ic.beginBatchEdit()
        commitComposingInternal()
        if (typed.isNotEmpty()) ic.deleteSurroundingText(typed.length, 0)
        ic.commitText(text, 1)
        ic.endBatchEdit()
        lastCheckedSegment = text
        scheduleDraftRead()
    }

    override fun onSuggestionForget(text: String) {
        ReplyStore.forget(this, text)
        readDraft()
        keyboardView?.showStatus("'$text' 학습 기록을 지웠습니다", R.color.kb_key_hint)
        refreshIdleBanner()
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

    private companion object {
        const val UNDO_KEEP_KEYS = 24
        const val DRAFT_READ_MS = 120L
        const val DRAFT_MAX_CHARS = 200
    }
}
