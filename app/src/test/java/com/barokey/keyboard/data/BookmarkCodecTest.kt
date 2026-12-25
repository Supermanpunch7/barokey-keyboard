package com.barokey.keyboard.data

import org.junit.Assert.assertEquals
import org.junit.Test

class BookmarkCodecTest {

    @Test
    fun testEncodeDecodeRoundTripWithMultilineAndSpecialChars() {
        val items = listOf(
            "안녕하세요! 확인 후 연락드리겠습니다.",
            "서울시 강남구 테헤란로 123\n2층 201호",
            "\"따옴표\" & 특수문자!"
        )
        val encoded = BookmarkCodec.encode(items)
        assertEquals(items, BookmarkCodec.decode(encoded))
    }

    @Test
    fun testAddFrontDeduplicatesAndIgnoresBlank() {
        val initial = listOf("문구1", "문구2", "문구3")
        assertEquals(initial, BookmarkCodec.addFront(initial, "   "))
        assertEquals(listOf("문구2", "문구1", "문구3"), BookmarkCodec.addFront(initial, " 문구2 "))
        assertEquals(listOf("새문구", "문구1", "문구2", "문구3"), BookmarkCodec.addFront(initial, "새문구"))
    }

    @Test
    fun testRemoveAtHandlesBoundsSafely() {
        val initial = listOf("A", "B", "C")
        assertEquals(listOf("A", "C"), BookmarkCodec.removeAt(initial, 1))
        assertEquals(initial, BookmarkCodec.removeAt(initial, 99))
        assertEquals(initial, BookmarkCodec.removeAt(initial, -1))
    }
}
