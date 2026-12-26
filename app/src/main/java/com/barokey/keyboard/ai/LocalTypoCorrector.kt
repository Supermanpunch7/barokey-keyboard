package com.barokey.keyboard.ai

/**
 * Instant, offline fixes for spellings that are wrong in every context.
 * Anything that depends on context is left to the AI correction.
 */
object LocalTypoCorrector {

    private val REPLACEMENTS = listOf(
        "됬" to "됐",
        "몇일" to "며칠",
        "어떻해" to "어떡해",
        "오랫만" to "오랜만",
        "설겆이" to "설거지",
        "역활" to "역할",
        "희안하" to "희한하",
        "희안한" to "희한한",
        "어의없" to "어이없",
        "웬지" to "왠지",
        "왠만" to "웬만",
        "일일히" to "일일이",
        "깨끗히" to "깨끗이",
        "곰곰히" to "곰곰이",
        "틈틈히" to "틈틈이",
        "않되" to "안되",
        "않돼" to "안돼",
        "않하" to "안하",
        "않했" to "안했"
    )

    private val PROMISE_REGEX = Regex("""([할갈볼줄올을낼쓸될])께(요?)$""")
    private val DOEYO_REGEX = Regex("""되요$""")
    private val EUPNIDA_REGEX = Regex("""([가-힣])읍니다$""")

    private val ENGLISH = mapOf(
        "teh" to "the",
        "adn" to "and",
        "recieve" to "receive",
        "seperate" to "separate",
        "definately" to "definitely"
    )

    private val TRAILING = charArrayOf('.', ',', '!', '?', '~')

    /** Returns the corrected [word], or null when there is nothing certain to fix. */
    fun fix(word: String): String? {
        val core = word.trimEnd(*TRAILING)
        if (core.length < 2 || core.contains("://") || core.contains('@')) return null
        ENGLISH[core]?.let { return it + word.substring(core.length) }

        var out = core
        for ((wrong, right) in REPLACEMENTS) out = out.replace(wrong, right)
        out = PROMISE_REGEX.replace(out, "$1게$2")
        out = DOEYO_REGEX.replace(out, "돼요")
        out = EUPNIDA_REGEX.replace(out) { m ->
            val stem = m.groupValues[1][0]
            val jong = (stem.code - 0xAC00) % 28
            if (jong == 20 || jong == 18) "${stem}습니다" else m.value // ㅆ, ㅄ
        }
        return if (out == core) null else out + word.substring(core.length)
    }
}
