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
}
