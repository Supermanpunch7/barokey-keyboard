package com.barokey.keyboard.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TextSegmenterTest {

    @Test
    fun testExtractActiveSegmentRespectsNewlineAndFiltersNoise() {
        assertEquals(
            "이상태에서 키보드쓰면 ",
            TextSegmenter.extractActiveSegment("이전 문단입니다.\n이상태에서 키보드쓰면 ")
        )
        assertNull(TextSegmenter.extractActiveSegment("https://example.com/test"))
        assertNull(TextSegmenter.extractActiveSegment("123456"))
        assertNull(TextSegmenter.extractActiveSegment("가"))
    }

    @Test
    fun testSanitizeCorrectionPreservesWhitespaceAndBlocksHallucinations() {
        val original = "이상태에서 키보드쓰면 "
        assertEquals(
            "이 상태에서 키보드 쓰면 ",
            TextSegmenter.sanitizeCorrection(original, "이 상태에서 키보드 쓰면")
        )
        // Same text -> null
        assertNull(TextSegmenter.sanitizeCorrection("안녕하세요 ", "안녕하세요"))
        // Wrapping quotes stripped
        assertEquals(
            "안녕하세요 ",
            TextSegmenter.sanitizeCorrection("안녀하세요 ", "\"안녕하세요\"")
        )
        // Hallucinated chatbot reply rejected
        assertNull(
            TextSegmenter.sanitizeCorrection(
                "안녕",
                "안녕하세요! 무엇을 도와드릴까요? 오늘 날씨가 정말 좋네요. 어떤 작업을 진행할까요?"
            )
        )
    }

    @Test
    fun testStrayJamoNeverSurvivesCorrection() {
        // Model left stray consonants/vowel in -> local safety net repairs them
        assertEquals(
            "또 음성을 못불러와 ㅠㅠ 수정해",
            TextSegmenter.sanitizeCorrection(
                "또 음성ㅇㄹ 못불러와 ㅜ 수정해",
                "또 음성ㅇㄹ 못불러와 ㅜ 수정해"
            )
        )
        // Composable jamo sequence becomes a syllable
        assertEquals("음성을", TextSegmenter.repairStrayJamo("음성ㅇㅡㄹ"))
        assertEquals("가나다", TextSegmenter.repairStrayJamo("ㄱㅏ나다"))
        // Lone vowel/consonant dropped, no double space left behind
        assertEquals("안녕 하세요", TextSegmenter.repairStrayJamo("안녕 ㅏ 하세요"))
        assertEquals("수정해", TextSegmenter.repairStrayJamo("수정해 ㄱ"))
        // Intentional emoticon runs are kept
        assertEquals("ㅋㅋㅋ", TextSegmenter.repairStrayJamo("ㅋㅋㅋ"))
        assertEquals("슬퍼 ㅠㅠ", TextSegmenter.repairStrayJamo("슬퍼 ㅠㅠ"))
        // Detection
        assertEquals(true, TextSegmenter.hasStrayJamo("음성ㅇㄹ"))
        assertEquals(true, TextSegmenter.hasStrayJamo("못불러와 ㅜ"))
        assertEquals(false, TextSegmenter.hasStrayJamo("음성을 못 불러와 ㅠㅠ"))
        assertEquals(false, TextSegmenter.hasStrayJamo("ㅋㅋㅋ 웃겨"))
    }

    @Test
    fun testComputeSafeReplacementExactAndAsyncTail() {
        val target = "이상태에서 키보드쓰면 "
        val corrected = "이 상태에서 키보드 쓰면 "

        // Case A: exact cursor right after target
        val exact = TextSegmenter.computeSafeReplacement(
            currentBeforeCursor = "앞문장\n$target",
            originalTarget = target,
            correctedTarget = corrected
        )
        assertNotNull(exact)
        assertEquals(target.length, exact!!.deleteLength)
        assertEquals(corrected, exact.replacementText)

        // Case B: user kept typing "오타나 " while Gemini was in flight
        val tail = "오타나 "
        val asyncPlan = TextSegmenter.computeSafeReplacement(
            currentBeforeCursor = "앞문장\n$target$tail",
            originalTarget = target,
            correctedTarget = corrected
        )
        assertNotNull(asyncPlan)
        assertEquals(target.length + tail.length, asyncPlan!!.deleteLength)
        assertEquals(corrected + tail, asyncPlan.replacementText)

        // Case C: user deleted part of target -> abort replacement safely
        val aborted = TextSegmenter.computeSafeReplacement(
            currentBeforeCursor = "앞문장\n이상태에서 키보",
            originalTarget = target,
            correctedTarget = corrected
        )
        assertNull(aborted)
    }

    @Test
    fun testIntentionalJamoIsKept() {
        for (t in listOf("웃겨 ㅋ", "웃겨ㅎ", "ㅇㅇ 알겠어", "ㄱㅅ", "ㅋㅋㅎㅎ", "슬퍼 ㅠㅜ", "ㅋㅋㅋㅠㅠ")) {
            assertEquals(false, TextSegmenter.hasStrayJamo(t))
            assertEquals(t, TextSegmenter.repairStrayJamo(t))
        }
        assertEquals("한다", TextSegmenter.repairStrayJamo("하ㄴ다"))
    }

    @Test
    fun testRewritesAndChangedNumbersAreRejected() {
        assertNull(TextSegmenter.sanitizeCorrection("내일 3시에 만나", "내일 4시에 만나"))
        assertNull(TextSegmenter.sanitizeCorrection("오늘 저녁 뭐 먹을까", "김치찌개를 추천해 드릴게요"))
        assertEquals("오늘 날씨가 좋아", TextSegmenter.sanitizeCorrection("오늘날시가 조아", "오늘 날씨가 좋아"))
    }

    @Test
    fun testUnfinishedWordAndRestoredText() {
        assertEquals("오늘 날씨가 ", TextSegmenter.dropUnfinishedWord("오늘 날씨가 조"))
        assertEquals("좋아.", TextSegmenter.dropUnfinishedWord("좋아."))
        assertEquals("", TextSegmenter.dropUnfinishedWord("안녕"))
        assertEquals(true, TextSegmenter.endsMidSyllable("오늘 ㄴ"))
        assertEquals(false, TextSegmenter.endsMidSyllable("오늘 ㅋㅋ"))
        assertEquals(" 다음", TextSegmenter.skipRestored("원래대로 다음", "원래대로"))
        assertEquals(0, TextSegmenter.commonPrefixLength("\uD83D\uDE00", "\uD83D\uDE01"))
    }
}
