package com.barokey.keyboard.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HangulAutomataTest {

    private fun typeSequence(jamos: String): String {
        val automata = HangulAutomata()
        val committed = StringBuilder()
        for (c in jamos) {
            if (c == ' ') {
                committed.append(automata.flush())
                committed.append(' ')
            } else {
                val res = automata.inputJamo(c)
                committed.append(res.committed)
            }
        }
        committed.append(automata.flush())
        return committed.toString()
    }

    @Test
    fun testBasicKoreanSentence() {
        // 안녕하세요
        assertEquals("안녕하세요", typeSequence("ㅇㅏㄴㄴㅕㅇㅎㅏㅅㅔㅇㅛ"))
    }

    @Test
    fun testCompoundVowelsAndDoubleConsonants() {
        // 괜찮아요 = ㄱ ㅗ ㅐ ㄴ ㅊ ㅏ ㄴ ㅎ ㅇ ㅏ ㅇ ㅛ
        assertEquals("괜찮아요", typeSequence("ㄱㅗㅐㄴㅊㅏㄴㅎㅇㅏㅇㅛ"))
        // 띄어쓰기 = ㄸ ㅡ ㅣ ㅇ ㅓ ㅆ ㅡ ㄱ ㅣ
        assertEquals("띄어쓰기", typeSequence("ㄸㅡㅣㅇㅓㅆㅡㄱㅣ"))
    }

    @Test
    fun testCompoundJongseongAndDokkaebiBul() {
        // 닭 = ㄷ ㅏ ㄹ ㄱ
        assertEquals("닭", typeSequence("ㄷㅏㄹㄱ"))
        // 읽어 = ㅇ ㅣ ㄹ ㄱ ㅓ -> 일거 (standard 2-beolsik split)
        assertEquals("일거", typeSequence("ㅇㅣㄹㄱㅓ"))
        // 없어 = ㅇ ㅓ ㅂ ㅅ ㅓ -> 업서
        assertEquals("업서", typeSequence("ㅇㅓㅂㅅㅓ"))
        // 읽고 = ㅇ ㅣ ㄹ ㄱ ㄱ ㅗ -> 읽고
        assertEquals("읽고", typeSequence("ㅇㅣㄹㄱㄱㅗ"))
        // 한아 = ㅎ ㅏ ㄴ ㅏ -> 하나
        assertEquals("하나", typeSequence("ㅎㅏㄴㅏ"))
    }

    @Test
    fun testConsonantsThatCannotBeJongseong() {
        // 아빠 = ㅇ ㅏ ㅃ ㅏ (ㅃ cannot be jongseong, must start new syllable)
        assertEquals("아빠", typeSequence("ㅇㅏㅃㅏ"))
        // 어때 = ㅇ ㅓ ㄸ ㅐ
        assertEquals("어때", typeSequence("ㅇㅓㄸㅐ"))
        // 진짜 = ㅈ ㅣ ㄴ ㅉ ㅏ
        assertEquals("진짜", typeSequence("ㅈㅣㄴㅉㅏ"))
    }

    @Test
    fun testBackspaceStepByStep() {
        val a = HangulAutomata()
        "ㄷㅏㄹㄱ".forEach { a.inputJamo(it) }
        assertEquals("닭", a.currentComposingText())

        assertEquals(Pair(true, "달"), a.backspace())
        assertEquals(Pair(true, "다"), a.backspace())
        assertEquals(Pair(true, "ㄷ"), a.backspace())
        assertEquals(Pair(true, ""), a.backspace())
        assertFalse(a.isComposing)
        assertEquals(Pair(false, ""), a.backspace())

        // Compound vowel backspace: 왜 -> 오 -> ㅇ -> ""
        "ㅇㅗㅐ".forEach { a.inputJamo(it) }
        assertEquals("왜", a.currentComposingText())
        assertTrue(a.isComposing)
        assertEquals(Pair(true, "오"), a.backspace())
        assertEquals(Pair(true, "ㅇ"), a.backspace())
        assertEquals(Pair(true, ""), a.backspace())
    }

    @Test
    fun testLoadContinuesAFinishedSyllable() {
        val automata = HangulAutomata()
        assertEquals(true, automata.load('좋'))
        assertEquals("좋", automata.currentComposingText())
        val next = automata.inputJamo('ㅏ')
        assertEquals("조", next.committed)
        assertEquals("하", next.composing)
        assertEquals(false, automata.load('a'))
        assertEquals(false, automata.isComposing)
    }

    @Test
    fun testExpectation() {
        val automata = HangulAutomata()
        assertEquals(JamoExpectation.NONE, automata.expectation())
        automata.inputJamo('ㅎ')
        assertEquals(JamoExpectation.VOWEL, automata.expectation())
        automata.inputJamo('ㅗ')
        assertEquals(JamoExpectation.NONE, automata.expectation()) // ㅘ still possible
        automata.inputJamo('ㅏ')
        assertEquals(JamoExpectation.CONSONANT, automata.expectation())
    }
}
