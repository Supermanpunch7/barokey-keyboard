package com.barokey.keyboard.ime

/** What the Hangul automaton can sensibly accept next. Used to settle touches on a key border. */
enum class JamoExpectation { NONE, VOWEL, CONSONANT }

/**
 * Pure geometry of the key grid. Every point resolves to a key: gaps between keys and the
 * outer padding belong to the nearest key, so a tap is never silently dropped.
 */
class KeyGrid(
    private val rows: List<List<KeySpec>>,
    private val left: Float,
    private val top: Float,
    private val width: Float,
    private val rowPitch: Float,
    private val keyMargin: Float = 0f
) {
    data class Hit(val row: Int, val col: Int, val key: KeySpec)

    fun hit(x: Float, y: Float, expectation: JamoExpectation = JamoExpectation.NONE, composing: String = ""): Hit? {
        if (rows.isEmpty() || width <= 0f || rowPitch <= 0f) return null
        val rowIdx = Math.floor(((y - top) / rowPitch).toDouble()).toInt().coerceIn(0, rows.size - 1)
        val row = rows[rowIdx]
        if (row.isEmpty()) return null

        val unit = (width - 2 * keyMargin * row.size) / row.sumOf { it.weight.toDouble() }.toFloat()
        var start = left
        var col = row.size - 1
        for (i in row.indices) {
            val end = start + row[i].weight * unit + 2 * keyMargin
            if (x < end || i == row.size - 1) {
                col = i
                break
            }
            start = end
        }

        val keyWidth = row[col].weight * unit + 2 * keyMargin
        val neighbor = when {
            x < start + keyWidth * BORDER_RATIO -> col - 1
            x > start + keyWidth * (1 - BORDER_RATIO) -> col + 1
            else -> -1
        }
        if (neighbor in row.indices &&
            !fits(row[col], expectation) && fits(row[neighbor], expectation) &&
            isJamoKey(row[col]) && !isDeliberate(row[col], composing)
        ) {
            col = neighbor
        }
        return Hit(rowIdx, col, row[col])
    }

    /** ㅎㅎ, ㅅㅅ repeat a consonant; 해ㅠㅠ, 네ㅜㅜ add a vowel after a finished syllable. */
    private fun isDeliberate(key: KeySpec, composing: String): Boolean =
        key.output == composing || key.output == "ㅠ" || key.output == "ㅜ"

    private fun isJamoKey(key: KeySpec): Boolean =
        key.action == KeyAction.CHAR && key.output.length == 1 && HangulAutomata.isHangulJamo(key.output[0])

    private fun fits(key: KeySpec, expectation: JamoExpectation): Boolean = when (expectation) {
        JamoExpectation.NONE -> true
        JamoExpectation.VOWEL -> isJamoKey(key) && HangulAutomata.isVowel(key.output[0])
        JamoExpectation.CONSONANT -> isJamoKey(key) && !HangulAutomata.isVowel(key.output[0])
    }

    companion object {
        /** Only the outer 15% of a key can be handed to its neighbour. */
        const val BORDER_RATIO = 0.15f
    }
}

/**
 * Turns raw pointer events into key presses in the order the fingers came DOWN.
 *
 * With two thumbs the next key often goes down before the previous one is lifted. The
 * earlier key is emitted at that moment, so letters can neither swap places nor get lost.
 */
class KeyPressTracker(private val host: Host) {

    interface Host {
        /** Shift and backspace act as soon as they are touched. */
        fun onImmediate(key: KeySpec)
        fun onTap(key: KeySpec)
        fun onLongPress(key: KeySpec)
        fun onPressed(hit: KeyGrid.Hit)
        fun onReleased(hit: KeyGrid.Hit)
        fun startTimers(key: KeySpec)
        fun stopTimers()
    }

    private class Press(val pointerId: Int, val hit: KeyGrid.Hit, var consumed: Boolean)

    private var current: Press? = null

    /** [resolve] runs after the earlier key was emitted, because that key may switch layouts. */
    fun down(pointerId: Int, resolve: () -> KeyGrid.Hit?) {
        finishCurrent(emit = true)
        val hit = resolve() ?: return
        val immediate = hit.key.action == KeyAction.SHIFT || hit.key.action == KeyAction.BACKSPACE
        current = Press(pointerId, hit, consumed = immediate)
        host.onPressed(hit)
        if (immediate) host.onImmediate(hit.key)
        host.startTimers(hit.key)
    }

    fun up(pointerId: Int) {
        if (current?.pointerId == pointerId) finishCurrent(emit = true)
    }

    fun cancel() = finishCurrent(emit = false)

    fun longPressTimeout() {
        val press = current ?: return
        if (press.consumed || press.hit.key.longPressOutput == null) return
        press.consumed = true
        host.onLongPress(press.hit.key)
    }

    private fun finishCurrent(emit: Boolean) {
        val press = current ?: return
        current = null
        host.stopTimers()
        host.onReleased(press.hit)
        if (emit && !press.consumed) host.onTap(press.hit.key)
    }
}
