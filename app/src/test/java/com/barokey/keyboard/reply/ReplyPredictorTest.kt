package com.barokey.keyboard.reply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyPredictorTest {

    private val day = 24L * 60 * 60 * 1000

    private fun learnAll(vararg texts: String) =
        texts.fold(emptyList<LearnedReply>()) { known, text -> ReplyPredictor.learn(known, text, 0L) }

    @Test
    fun emptyDraftOffersRepeatedRepliesFirst() {
        val known = learnAll("지금 가는 중", "배포해줘", "배포해줘", "한 번만 보낸 말")
        val result = ReplyPredictor.suggest(known, "", 0L)
        assertEquals("배포해줘", result.first())
        assertFalse("한 번만 보낸 말" in result)
        assertTrue("ㅇㅇ" in result)
    }

    @Test
    fun recentRepliesBeatOldOnes() {
        var known = learnAll("옛날 말", "옛날 말", "옛날 말")
        repeat(2) { known = ReplyPredictor.learn(known, "요즘 말", 60 * day) }
        assertEquals("요즘 말", ReplyPredictor.suggest(known, "", 60 * day).first())
    }

    @Test
    fun completesWhileASyllableIsOpen() {
        listOf("ㅂ", "배", "뱊", "배포", "배포해").forEach {
            assertTrue(it, ReplyPredictor.completes("배포해줘", it))
        }
        assertTrue(ReplyPredictor.completes("과자", "고"))
        assertTrue(ReplyPredictor.completes("Okay", "ok"))
        assertFalse(ReplyPredictor.completes("배포해줘", "배고"))
        assertFalse(ReplyPredictor.completes("배포해줘", "배포해줘"))
        assertFalse(ReplyPredictor.completes("배포해줘", "배포해줘 "))
    }

    @Test
    fun privateLookingTextIsNotLearned() {
        listOf(
            "인증번호 482913", "010-1234-5678", "계좌 110 234 567890", "a@b.com", "https://x.kr/a",
            "첫 줄\n둘째 줄", "가".repeat(61), "  ", "?!"
        ).forEach { assertNull(it, ReplyPredictor.learnable(it)) }
        assertEquals("3시에 봐", ReplyPredictor.learnable(" 3시에 봐 "))
    }

    @Test
    fun survivesSavingAndBrokenFiles() {
        val known = learnAll("네 \"좋아요\"", "ㅇㅇ", "ㅇㅇ")
        assertEquals(known, ReplyPredictor.decode(ReplyPredictor.encode(known)))
        assertEquals(emptyList<LearnedReply>(), ReplyPredictor.decode("{broken"))
    }
}
