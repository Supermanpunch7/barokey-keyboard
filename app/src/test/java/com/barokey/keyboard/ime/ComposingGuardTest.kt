package com.barokey.keyboard.ime

import com.barokey.keyboard.ime.ComposingGuard.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class ComposingGuardTest {

    @Test
    fun lateReportFromPreviousKeyKeepsTheSyllable() {
        // Report says cursor 3 without region; the editor is already at 4 with ㅎ composing
        assertEquals(Action.KEEP, ComposingGuard.decide("ㅎ", 3, 3, -1, 4, "ㅎ"))
    }

    @Test
    fun realCursorMoveFinishes() {
        assertEquals(Action.FINISH, ComposingGuard.decide("하", 1, 1, 5, 1, "가"))
        assertEquals(Action.FINISH, ComposingGuard.decide("하", 0, 0, -1, 0, ""))
        assertEquals(Action.FINISH, ComposingGuard.decide("하", 0, 5, 5, 5, "하"))
    }

    @Test
    fun droppedRegionIsAttachedAgain() {
        assertEquals(Action.REATTACH, ComposingGuard.decide("하", 5, 5, -1, 5, "하"))
        assertEquals(Action.KEEP, ComposingGuard.decide("하", 5, 5, -1, null, null))
    }
}
