package com.barokey.keyboard.reply

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow

data class LearnedReply(val text: String, val count: Int, val lastUsedMs: Long)

/** Learns which messages the user sends and guesses the next one. No Android, no network. */
object ReplyPredictor {

    const val MAX_SUGGESTIONS = 5
    private const val MAX_ENTRIES = 300
    private const val MAX_LENGTH = 60
    private const val HALF_LIFE_MS = 14.0 * 24 * 60 * 60 * 1000

    /** Shown until enough of the user's own replies are known. */
    private val DEFAULTS = listOf("ㅇㅇ", "네", "알겠습니다", "감사합니다", "좋아요")

    private val LINK = Regex("""https?:|www\.|@""", RegexOption.IGNORE_CASE)

    /** Codes, phone, card and account numbers: four or more digits, even if separated. */
    private val LONG_NUMBER = Regex("""\d(?:[ -]?\d){3,}""")

    /** Null if the text must not be remembered. */
    fun learnable(raw: String): String? {
        val text = raw.trim()
        return text.takeIf {
            it.isNotEmpty() && it.length <= MAX_LENGTH && '\n' !in it &&
                it.any(Char::isLetter) && !LINK.containsMatchIn(it) && !LONG_NUMBER.containsMatchIn(it)
        }
    }

    fun learn(known: List<LearnedReply>, raw: String, nowMs: Long): List<LearnedReply> {
        val text = learnable(raw) ?: return known
        val count = known.firstOrNull { it.text == text }?.count ?: 0
        return (known.filterNot { it.text == text } + LearnedReply(text, count + 1, nowMs))
            .sortedByDescending { score(it, nowMs) }
            .take(MAX_ENTRIES)
    }

    /** Replies that complete [draft]; for an empty draft, the ones sent repeatedly. */
    fun suggest(known: List<LearnedReply>, draft: String, nowMs: Long): List<String> {
        val typed = draft.trimStart()
        val ranked = known.sortedByDescending { score(it, nowMs) }
        val own = if (typed.isEmpty()) {
            ranked.filter { it.count >= 2 }.map { it.text }
        } else {
            ranked.map { it.text }
        }
        return (own + DEFAULTS).distinct().filter { completes(it, typed) }.take(MAX_SUGGESTIONS)
    }

    /** True if [reply] continues [typed], also in the middle of a syllable ("뱊" continues to "배포"). */
    fun completes(reply: String, typed: String): Boolean {
        val start = typed.trimStart()
        return reply != start.trimEnd() && jamo(reply).startsWith(jamo(start), ignoreCase = true)
    }

    private fun score(reply: LearnedReply, nowMs: Long): Double =
        reply.count * 0.5.pow((nowMs - reply.lastUsedMs).coerceAtLeast(0L) / HALF_LIFE_MS)

    private val CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private val JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    private val JONG = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"
    private val PAIRS = mapOf(
        'ㅘ' to "ㅗㅏ", 'ㅙ' to "ㅗㅐ", 'ㅚ' to "ㅗㅣ", 'ㅝ' to "ㅜㅓ", 'ㅞ' to "ㅜㅔ", 'ㅟ' to "ㅜㅣ", 'ㅢ' to "ㅡㅣ",
        'ㄳ' to "ㄱㅅ", 'ㄵ' to "ㄴㅈ", 'ㄶ' to "ㄴㅎ", 'ㄺ' to "ㄹㄱ", 'ㄻ' to "ㄹㅁ", 'ㄼ' to "ㄹㅂ", 'ㄽ' to "ㄹㅅ",
        'ㄾ' to "ㄹㅌ", 'ㄿ' to "ㄹㅍ", 'ㅀ' to "ㄹㅎ", 'ㅄ' to "ㅂㅅ"
    )

    /** Spells the text out as the keys pressed for it. */
    private fun jamo(text: String): String = buildString {
        fun put(c: Char) { append(PAIRS[c] ?: c) }
        text.forEach { c ->
            if (c in '가'..'힣') {
                val index = c - '가'
                put(CHO[index / 588])
                put(JUNG[index % 588 / 28])
                if (index % 28 != 0) put(JONG[index % 28])
            } else {
                put(c)
            }
        }
    }

    fun encode(known: List<LearnedReply>): String = JSONArray().apply {
        known.forEach { put(JSONObject().put("t", it.text).put("n", it.count).put("at", it.lastUsedMs)) }
    }.toString()

    fun decode(json: String): List<LearnedReply> = try {
        val array = JSONArray(json)
        (0 until array.length()).map {
            val item = array.getJSONObject(it)
            LearnedReply(item.getString("t"), item.getInt("n"), item.getLong("at"))
        }
    } catch (_: Exception) {
        emptyList()
    }
}
