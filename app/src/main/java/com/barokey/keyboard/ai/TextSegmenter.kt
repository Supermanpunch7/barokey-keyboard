package com.barokey.keyboard.ai

/**
 * Extracts the active clause/sentence before the cursor and validates safe
 * async replacement even if the user kept typing while the AI request ran.
 */
object TextSegmenter {

    private const val MAX_SEGMENT_CHARS = 160
    private val URL_REGEX = Regex("""^(https?://|www\.)\S*$""", RegexOption.IGNORE_CASE)
    private val EMAIL_REGEX = Regex("""^[\w.+-]+@[\w.-]+\.[a-zA-Z]{2,}$""")
    private val HAS_LETTER_REGEX = Regex("""[가-힣ㄱ-ㅎㅏ-ㅣa-zA-Z]""")

    /**
     * Returns the trailing segment of [textBeforeCursor] that should be sent for correction,
     * or null if there is nothing meaningful to correct.
     */
    fun extractActiveSegment(textBeforeCursor: String): String? {
        if (textBeforeCursor.isEmpty()) return null

        // Stay on the current line only
        val lastNewline = textBeforeCursor.lastIndexOf('\n')
        var segment = if (lastNewline >= 0) {
            textBeforeCursor.substring(lastNewline + 1)
        } else {
            textBeforeCursor
        }

        // If very long, trim to the latest sentence boundary keeping recent context
        if (segment.length > MAX_SEGMENT_CHARS) {
            val windowStart = segment.length - MAX_SEGMENT_CHARS
            val slice = segment.substring(windowStart)
            val boundary = findFirstSentenceBoundary(slice)
            segment = if (boundary != null && boundary < slice.length - 10) {
                slice.substring(boundary)
            } else {
                // Fall back to first space to avoid cutting a word in half
                val spaceIdx = slice.indexOf(' ')
                if (spaceIdx in 1 until (slice.length - 5)) {
                    slice.substring(spaceIdx + 1)
                } else {
                    slice
                }
            }
        }

        val trimmed = segment.trim()
        if (trimmed.length < 2) return null
        if (!HAS_LETTER_REGEX.containsMatchIn(trimmed)) return null
        if (URL_REGEX.matches(trimmed) || EMAIL_REGEX.matches(trimmed)) return null

        return segment
    }

    private fun findFirstSentenceBoundary(text: String): Int? {
        for (i in 0 until text.length - 1) {
            val c = text[i]
            if ((c == '.' || c == '?' || c == '!') && text[i + 1] == ' ') {
                return i + 2
            }
        }
        return null
    }

    /**
     * Sanitizes the AI model output and preserves exact leading/trailing whitespace
     * from [original]. Returns null if the output should be rejected or equals [original].
     */
    fun sanitizeCorrection(original: String, rawCandidate: String?): String? {
        if (rawCandidate.isNullOrBlank()) return null

        var cleaned = rawCandidate.trim()

        // Strip accidental markdown code fences or wrapping quotes
        if (cleaned.startsWith("```") && cleaned.endsWith("```")) {
            cleaned = cleaned.removePrefix("```").removeSuffix("```").trim()
        }
        if (cleaned.length >= 2 &&
            ((cleaned.startsWith("\"") && cleaned.endsWith("\"") && !original.trim().startsWith("\"")) ||
                (cleaned.startsWith("'") && cleaned.endsWith("'") && !original.trim().startsWith("'")))
        ) {
            cleaned = cleaned.substring(1, cleaned.length - 1)
        }

        // Guard: if original was single-line, reject multi-line conversational replies
        if (!original.contains('\n') && cleaned.contains('\n')) {
            val firstLine = cleaned.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return null
            cleaned = firstLine
        }

        // Guard: prevent hallucinated long replies
        val origTrimmed = original.trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.length > (origTrimmed.length * 1.65 + 16).toInt()) return null
        if (origTrimmed.length >= 6 && cleaned.length < (origTrimmed.length * 0.4).toInt()) return null

        // Re-apply exact leading and trailing whitespace from original
        val leadingWs = original.takeWhile { it == ' ' || it == '\t' }
        val trailingWs = original.takeLastWhile { it == ' ' || it == '\t' }
        var finalResult = leadingWs + cleaned.trim() + trailingWs

        // Safety net: stray standalone jamo (단자음/단모음, e.g. 음성ㅇㄹ, ㅜ)
        // must never survive correction, even if the model left them in.
        if (hasStrayJamo(finalResult)) {
            finalResult = leadingWs + repairStrayJamo(cleaned.trim()) + trailingWs
        }

        return if (finalResult == original) null else finalResult
    }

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

    // Consonant-only fragments of common particles (vowel dropped while typing)
    private val JAMO_FRAGMENT_MAP = mapOf(
        "ㅇㄹ" to "을"
    )

    private fun isJamo(c: Char): Boolean = c in 'ㄱ'..'ㅣ'

    private fun isEmoticonRun(run: String): Boolean =
        run.length >= 2 && run.all { it == run[0] } && run[0] in "ㅋㅎㅠㅜ"

    /** True if [text] contains standalone jamo that is not an emoticon run (ㅋㅋ, ㅠㅠ…). */
    fun hasStrayJamo(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            if (isJamo(text[i])) {
                var j = i
                while (j < text.length && isJamo(text[j])) j++
                if (!isEmoticonRun(text.substring(i, j))) return true
                i = j
            } else {
                i++
            }
        }
        return false
    }

    /**
     * Local fallback that removes/recombines stray standalone jamo:
     * composable sequences become syllables (ㅇㅡㄹ → 을), known particle
     * fragments are restored (ㅇㄹ → 을), a lone ㅜ/ㅠ becomes ㅠㅠ, and any
     * other leftover single consonant/vowel is dropped so it never shows.
     * Intentional emoticon runs (ㅋㅋㅋ, ㅎㅎ, ㅠㅠ, ㅜㅜ) are kept.
     */
    fun repairStrayJamo(text: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            if (!isJamo(text[i])) {
                sb.append(text[i])
                i++
                continue
            }
            var j = i
            while (j < text.length && isJamo(text[j])) j++
            sb.append(repairJamoRun(text.substring(i, j)))
            i = j
        }
        // Dropping a stray jamo can leave double spaces behind
        return sb.toString().replace(Regex(" {2,}"), " ").trim()
    }

    private fun repairJamoRun(run: String): String {
        if (isEmoticonRun(run)) return run
        JAMO_FRAGMENT_MAP[run]?.let { return it }

        val sb = StringBuilder()
        var i = 0
        while (i < run.length) {
            val choIdx = CHOSEONG.indexOf(run[i])
            val jungIdx = if (i + 1 < run.length) JUNGSEONG.indexOf(run[i + 1]) else -1
            if (choIdx >= 0 && jungIdx >= 0) {
                var jongIdx = 0
                var consumed = 2
                if (i + 2 < run.length) {
                    val candJong = JONGSEONG.indexOf(run[i + 2])
                    val afterIsVowel = i + 3 < run.length && JUNGSEONG.indexOf(run[i + 3]) >= 0
                    if (candJong > 0 && !afterIsVowel) {
                        jongIdx = candJong
                        consumed = 3
                    }
                }
                sb.append((0xAC00 + (choIdx * 21 + jungIdx) * 28 + jongIdx).toChar())
                i += consumed
            } else if (run[i] == 'ㅜ' || run[i] == 'ㅠ') {
                sb.append("ㅠㅠ")
                i++
            } else {
                // Leftover single consonant/vowel: drop it so it never shows
                i++
            }
        }
        return sb.toString()
    }

    data class ReplacementPlan(
        val deleteLength: Int,
        val replacementText: String,
        val originalTarget: String,
        val correctedTarget: String
    )

    /**
     * Given [currentBeforeCursor] (read AFTER the async AI call completes),
     * verifies whether [originalTarget] is still intact at the end of the text
     * (possibly followed by a short committed [tail] typed while waiting).
     */
    fun computeSafeReplacement(
        currentBeforeCursor: String,
        originalTarget: String,
        correctedTarget: String,
        maxTailLength: Int = 32
    ): ReplacementPlan? {
        if (originalTarget.isEmpty() || originalTarget == correctedTarget) return null

        // Fast path: cursor is still right after originalTarget
        if (currentBeforeCursor.endsWith(originalTarget)) {
            return ReplacementPlan(
                deleteLength = originalTarget.length,
                replacementText = correctedTarget,
                originalTarget = originalTarget,
                correctedTarget = correctedTarget
            )
        }

        // Async typing path: user typed a short tail after originalTarget
        val searchWindowStart = (currentBeforeCursor.length - originalTarget.length - maxTailLength)
            .coerceAtLeast(0)
        val idx = currentBeforeCursor.lastIndexOf(originalTarget)
        if (idx >= searchWindowStart) {
            val tail = currentBeforeCursor.substring(idx + originalTarget.length)
            // Don't cross newlines in tail
            if (!tail.contains('\n') && tail.length <= maxTailLength) {
                return ReplacementPlan(
                    deleteLength = originalTarget.length + tail.length,
                    replacementText = correctedTarget + tail,
                    originalTarget = originalTarget + tail,
                    correctedTarget = correctedTarget + tail
                )
            }
        }

        return null
    }
}
