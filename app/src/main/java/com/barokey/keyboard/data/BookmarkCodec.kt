package com.barokey.keyboard.data

import org.json.JSONArray

/**
 * Pure JSON serialization & list manipulation helpers for saved bookmark phrases.
 */
object BookmarkCodec {

    private const val MAX_BOOKMARKS = 50

    fun decode(rawJson: String?): List<String> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i, "").trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun encode(items: List<String>): String {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        return arr.toString()
    }

    fun addFront(existing: List<String>, rawText: String): List<String> {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return existing
        val deduped = existing.filterNot { it == cleaned }
        return (listOf(cleaned) + deduped).take(MAX_BOOKMARKS)
    }

    fun removeAt(existing: List<String>, index: Int): List<String> {
        if (index !in existing.indices) return existing
        return existing.filterIndexed { i, _ -> i != index }
    }
}
