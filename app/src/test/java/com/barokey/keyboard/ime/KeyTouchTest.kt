package com.barokey.keyboard.ime

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyTouchTest {

    private val grid = KeyGrid(KeyboardLayouts.koreanRows, 3f, 0f, 354f, 56f, 2f)

    private class Recorder : KeyPressTracker.Host {
        val log = mutableListOf<String>()
        override fun onImmediate(key: KeySpec) { log += "now:${key.label}" }
        override fun onTap(key: KeySpec) { log += key.output }
        override fun onLongPress(key: KeySpec) { log += "long:${key.longPressOutput}" }
        override fun onPressed(hit: KeyGrid.Hit) = Unit
        override fun onReleased(hit: KeyGrid.Hit) = Unit
        override fun startTimers(key: KeySpec) = Unit
        override fun stopTimers() = Unit
    }

    private fun hitOf(label: String): KeyGrid.Hit {
        KeyboardLayouts.koreanRows.forEachIndexed { r, row ->
            row.forEachIndexed { c, key -> if (key.label == label) return KeyGrid.Hit(r, c, key) }
        }
        error(label)
    }

    @Test
    fun overlappingThumbsKeepPressOrder() {
        val rec = Recorder()
        val tracker = KeyPressTracker(rec)
        tracker.down(0) { hitOf("ㅎ") }
        tracker.down(1) { hitOf("ㅏ") }
        tracker.up(1) // second finger lifts first
        tracker.up(0)
        assertEquals(listOf("ㅎ", "ㅏ"), rec.log)
    }

    @Test
    fun shiftWhileLetterIsStillDownDoesNotLoseTheLetter() {
        val rec = Recorder()
        val tracker = KeyPressTracker(rec)
        tracker.down(0) { hitOf("ㅏ") }
        tracker.down(1) { hitOf("⇧") }
        tracker.up(0)
        tracker.up(1)
        assertEquals(listOf("ㅏ", "now:⇧"), rec.log)
    }

    @Test
    fun longPressAndCancelEmitNoExtraLetter() {
        val rec = Recorder()
        val tracker = KeyPressTracker(rec)
        tracker.down(0) { hitOf("ㅂ") }
        tracker.longPressTimeout()
        tracker.up(0)
        tracker.down(0) { hitOf("ㅈ") }
        tracker.cancel()
        tracker.up(0)
        assertEquals(listOf("long:1"), rec.log)
    }

    @Test
    fun everyPointHitsAKeyIncludingGapsAndPadding() {
        for (x in -5..370) for (y in -5..240) checkNotNull(grid.hit(x.toFloat(), y.toFloat()))
        assertEquals("ㅂ", grid.hit(0f, 0f)!!.key.label)
        assertEquals("↵", grid.hit(360f, 233f)!!.key.label)
    }

    @Test
    fun borderTouchFollowsHangulContext() {
        // Middle row: 9 equal keys, ㅎ | ㅗ border at 3 + 354 * 5 / 9
        val border = 3f + 354f * 5 / 9
        val y = 80f
        assertEquals("ㅎ", grid.hit(border - 3, y)!!.key.label)
        assertEquals("ㅗ", grid.hit(border - 3, y, JamoExpectation.VOWEL, "ㅇ")!!.key.label)
        assertEquals("ㅎ", grid.hit(border + 3, y, JamoExpectation.CONSONANT, "해")!!.key.label)
        // Clearly inside a key, or a repeated consonant: never moved
        assertEquals("ㅎ", grid.hit(border - 15, y, JamoExpectation.VOWEL, "ㅇ")!!.key.label)
        assertEquals("ㅎ", grid.hit(border - 3, y, JamoExpectation.VOWEL, "ㅎ")!!.key.label)
    }
}
