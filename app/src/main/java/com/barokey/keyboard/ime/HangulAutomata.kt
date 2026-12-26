package com.barokey.keyboard.ime

/**
 * Standard Korean 2-Beolsik (두벌식) Hangul composition automaton.
 *
 * Pure state machine with zero Android dependencies so it can be unit-tested exhaustively.
 */
class HangulAutomata {

    data class UpdateResult(
        val committed: String = "",
        val composing: String = ""
    )

    private var cho: Int = -1
    private var jung: Int = -1
    private var jong: Int = 0 // 0 means no jongseong

    val isComposing: Boolean
        get() = cho != -1

    fun currentComposingText(): String {
        if (cho == -1) return ""
        if (jung == -1) return CHOSEONG[cho].toString()
        val code = HANGUL_BASE + (cho * 21 + jung) * 28 + jong
        return code.toChar().toString()
    }

    /** Which kind of jamo naturally follows the current state. */
    fun expectation(): JamoExpectation = when {
        cho == -1 -> JamoExpectation.NONE
        jung == -1 -> JamoExpectation.VOWEL
        jong == 0 && !canExtendVowel() -> JamoExpectation.CONSONANT
        else -> JamoExpectation.NONE
    }

    private fun canExtendVowel(): Boolean = COMPOUND_JUNG.keys.any { it.first == jung }

    /**
     * Continues composing from a finished syllable. Returns false (and stays empty)
     * if [syllable] is not a precomposed Hangul syllable.
     */
    fun load(syllable: Char): Boolean {
        reset()
        val index = syllable.code - HANGUL_BASE
        if (index !in 0 until 11172) return false
        cho = index / 588
        jung = index % 588 / 28
        jong = index % 28
        return true
    }

    /**
     * Resets internal state and returns any syllable that was being composed.
     */
    fun flush(): String {
        val text = currentComposingText()
        reset()
        return text
    }

    fun reset() {
        cho = -1
        jung = -1
        jong = 0
    }

    /**
     * Feeds a Korean Jamo character (consonant or vowel) into the automaton.
     */
    fun inputJamo(jamo: Char): UpdateResult {
        val choIdx = CHOSEONG.indexOf(jamo)
        val jungIdx = JUNGSEONG.indexOf(jamo)

        return when {
            choIdx != -1 -> handleConsonant(choIdx, jamo)
            jungIdx != -1 -> handleVowel(jungIdx, jamo)
            else -> {
                val flushed = flush()
                UpdateResult(committed = flushed + jamo, composing = "")
            }
        }
    }

    private fun handleConsonant(choIdx: Int, jamo: Char): UpdateResult {
        // State 0: empty -> start choseong
        if (cho == -1) {
            cho = choIdx
            return UpdateResult(composing = currentComposingText())
        }

        // State 1: choseong only -> commit old choseong, start new choseong
        if (jung == -1) {
            val committed = currentComposingText()
            cho = choIdx
            jung = -1
            jong = 0
            return UpdateResult(committed = committed, composing = currentComposingText())
        }

        // State 2: choseong + jungseong (no jongseong yet)
        if (jong == 0) {
            val jongIdx = JONGSEONG.indexOf(jamo)
            if (jongIdx > 0) {
                jong = jongIdx
                return UpdateResult(composing = currentComposingText())
            } else {
                // Consonant cannot be jongseong (ㄸ, ㅃ, ㅉ) -> commit and start new syllable
                val committed = currentComposingText()
                cho = choIdx
                jung = -1
                jong = 0
                return UpdateResult(committed = committed, composing = currentComposingText())
            }
        }

        // State 3: choseong + jungseong + jongseong
        val secondJongIdx = JONGSEONG.indexOf(jamo)
        if (secondJongIdx > 0) {
            val combined = COMPOUND_JONG[Pair(jong, secondJongIdx)]
            if (combined != null) {
                jong = combined
                return UpdateResult(composing = currentComposingText())
            }
        }

        // Cannot combine -> commit current syllable and start new choseong
        val committed = currentComposingText()
        cho = choIdx
        jung = -1
        jong = 0
        return UpdateResult(committed = committed, composing = currentComposingText())
    }

    private fun handleVowel(jungIdx: Int, jamo: Char): UpdateResult {
        // State 0: empty -> commit standalone vowel immediately
        if (cho == -1) {
            return UpdateResult(committed = jamo.toString(), composing = "")
        }

        // State 1: choseong only -> attach jungseong
        if (jung == -1) {
            jung = jungIdx
            return UpdateResult(composing = currentComposingText())
        }

        // State 2: choseong + jungseong (no jongseong)
        if (jong == 0) {
            val combined = COMPOUND_JUNG[Pair(jung, jungIdx)]
            if (combined != null) {
                jung = combined
                return UpdateResult(composing = currentComposingText())
            }
            // Cannot combine vowels -> commit syllable and commit standalone vowel
            val committed = currentComposingText() + jamo
            reset()
            return UpdateResult(committed = committed, composing = "")
        }

        // State 3: choseong + jungseong + jongseong -> split jongseong (도깨비불 현상)
        val split = SPLIT_JONG[jong]
        return if (split != null) {
            val (firstJong, secondJongChar) = split
            jong = firstJong
            val committed = currentComposingText()
            cho = CHOSEONG.indexOf(secondJongChar)
            jung = jungIdx
            jong = 0
            UpdateResult(committed = committed, composing = currentComposingText())
        } else {
            val movedChar = JONGSEONG[jong]
            jong = 0
            val committed = currentComposingText()
            cho = CHOSEONG.indexOf(movedChar)
            jung = jungIdx
            jong = 0
            UpdateResult(committed = committed, composing = currentComposingText())
        }
    }

    /**
     * Handles backspace inside the currently composing syllable.
     * Returns true if backspace was consumed by the automaton, false if automaton was empty.
     */
    fun backspace(): Pair<Boolean, String> {
        if (cho == -1) return Pair(false, "")

        if (jong != 0) {
            val split = SPLIT_JONG[jong]
            jong = split?.first ?: 0
            return Pair(true, currentComposingText())
        }

        if (jung != -1) {
            val splitVowel = SPLIT_JUNG[jung]
            jung = splitVowel ?: -1
            return Pair(true, currentComposingText())
        }

        // Only choseong remained
        reset()
        return Pair(true, "")
    }

    companion object {
        private const val HANGUL_BASE = 0xAC00

        private val CHOSEONG = charArrayOf(
            'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ',
            'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ'
        )

        private val JUNGSEONG = charArrayOf(
            'ㅏ', 'ㅐ', 'ㅑ', 'ㅒ', 'ㅓ', 'ㅔ', 'ㅕ', 'ㅖ', 'ㅗ', 'ㅘ', 'ㅙ',
            'ㅚ', 'ㅛ', 'ㅜ', 'ㅝ', 'ㅞ', 'ㅟ', 'ㅠ', 'ㅡ', 'ㅢ', 'ㅣ'
        )

        private val JONGSEONG = charArrayOf(
            '\u0000', 'ㄱ', 'ㄲ', 'ㄳ', 'ㄴ', 'ㄵ', 'ㄶ', 'ㄷ', 'ㄹ', 'ㄺ', 'ㄻ', 'ㄼ', 'ㄽ', 'ㄾ',
            'ㄿ', 'ㅀ', 'ㅁ', 'ㅂ', 'ㅄ', 'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ'
        )

        private val COMPOUND_JUNG: Map<Pair<Int, Int>, Int> = mapOf(
            Pair(8, 0) to 9,   // ㅗ + ㅏ = ㅘ
            Pair(8, 1) to 10,  // ㅗ + ㅐ = ㅙ
            Pair(8, 20) to 11, // ㅗ + ㅣ = ㅚ
            Pair(13, 4) to 14, // ㅜ + ㅓ = ㅝ
            Pair(13, 5) to 15, // ㅜ + ㅔ = ㅞ
            Pair(13, 20) to 16,// ㅜ + ㅣ = ㅟ
            Pair(18, 20) to 19 // ㅡ + ㅣ = ㅢ
        )

        private val SPLIT_JUNG: Map<Int, Int> = mapOf(
            9 to 8,   // ㅘ -> ㅗ
            10 to 8,  // ㅙ -> ㅗ
            11 to 8,  // ㅚ -> ㅗ
            14 to 13, // ㅝ -> ㅜ
            15 to 13, // ㅞ -> ㅜ
            16 to 13, // ㅟ -> ㅜ
            19 to 18  // ㅢ -> ㅡ
        )

        // Pair(firstJongIdx, secondJongIdx) -> combinedJongIdx
        private val COMPOUND_JONG: Map<Pair<Int, Int>, Int> = mapOf(
            Pair(1, 19) to 3,   // ㄱ + ㅅ = ㄳ
            Pair(4, 22) to 5,   // ㄴ + ㅈ = ㄵ
            Pair(4, 27) to 6,   // ㄴ + ㅎ = ㄶ
            Pair(8, 1) to 9,    // ㄹ + ㄱ = ㄺ
            Pair(8, 16) to 10,  // ㄹ + ㅁ = ㄻ
            Pair(8, 17) to 11,  // ㄹ + ㅂ = ㄼ
            Pair(8, 19) to 12,  // ㄹ + ㅅ = ㄽ
            Pair(8, 25) to 13,  // ㄹ + ㅌ = ㄾ
            Pair(8, 26) to 14,  // ㄹ + ㅍ = ㄿ
            Pair(8, 27) to 15,  // ㄹ + ㅎ = ㅀ
            Pair(17, 19) to 18  // ㅂ + ㅅ = ㅄ
        )

        // combinedJongIdx -> Pair(firstJongIdx, secondConsonantChar)
        private val SPLIT_JONG: Map<Int, Pair<Int, Char>> = mapOf(
            3 to Pair(1, 'ㅅ'),
            5 to Pair(4, 'ㅈ'),
            6 to Pair(4, 'ㅎ'),
            9 to Pair(8, 'ㄱ'),
            10 to Pair(8, 'ㅁ'),
            11 to Pair(8, 'ㅂ'),
            12 to Pair(8, 'ㅅ'),
            13 to Pair(8, 'ㅌ'),
            14 to Pair(8, 'ㅍ'),
            15 to Pair(8, 'ㅎ'),
            18 to Pair(17, 'ㅅ')
        )

        fun isVowel(c: Char): Boolean = JUNGSEONG.indexOf(c) != -1

        fun isHangulJamo(c: Char): Boolean =
            CHOSEONG.indexOf(c) != -1 || JUNGSEONG.indexOf(c) != -1
    }
}
