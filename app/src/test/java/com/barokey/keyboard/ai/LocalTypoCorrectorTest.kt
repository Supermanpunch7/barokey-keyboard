package com.barokey.keyboard.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalTypoCorrectorTest {

    @Test
    fun fixesCertainMisspellings() {
        mapOf(
            "됬어요" to "됐어요", "몇일" to "며칠", "할께요!" to "할게요!", "갈께" to "갈게",
            "안되요" to "안돼요", "했읍니다." to "했습니다.", "없읍니다" to "없습니다",
            "어떻해" to "어떡해", "teh" to "the"
        ).forEach { (wrong, right) -> assertEquals(right, LocalTypoCorrector.fix(wrong)) }
    }

    @Test
    fun leavesCorrectWordsAlone() {
        listOf("선생님께", "함께", "되고", "돼요", "읍니다", "않아", "https://됬.kr", "a", "")
            .forEach { assertNull(it, LocalTypoCorrector.fix(it)) }
    }
}
