package com.barokey.keyboard.ime

/**
 * Decides what a selection report from the editor means for the syllable being composed.
 *
 * Reports arrive asynchronously. While typing fast, a report about the previous keystroke can
 * arrive after the next syllable was started; treating it as a cursor move splits syllables
 * into stray jamo.
 */
object ComposingGuard {

    enum class Action { KEEP, REATTACH, FINISH }

    /** Cheap check that needs no round trip to the editor. */
    fun isConsistent(newSelStart: Int, newSelEnd: Int, candidatesEnd: Int): Boolean =
        candidatesEnd >= 0 && newSelStart == candidatesEnd && newSelEnd == candidatesEnd

    /**
     * @param actualCursor cursor position read from the editor now, null if unsupported
     * @param textBeforeCursor text right before the cursor now, null if unsupported
     */
    fun decide(
        composing: String,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesEnd: Int,
        actualCursor: Int?,
        textBeforeCursor: String?
    ): Action {
        if (isConsistent(newSelStart, newSelEnd, candidatesEnd)) return Action.KEEP
        // The editor has moved on since this report was sent: a newer one is on its way.
        if (actualCursor != null && actualCursor != newSelEnd) return Action.KEEP
        if (newSelStart != newSelEnd) return Action.FINISH
        // The composing region is known and the cursor is really somewhere else.
        if (candidatesEnd >= 0) return Action.FINISH
        // No region reported: the app dropped it, or never reports it.
        if (textBeforeCursor == null) return Action.KEEP
        if (!textBeforeCursor.endsWith(composing)) return Action.FINISH
        return if (actualCursor != null) Action.REATTACH else Action.KEEP
    }
}
