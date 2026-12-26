package com.barokey.keyboard.data

import android.content.Context
import android.content.SharedPreferences

enum class TriggerMode(val id: String, val label: String) {
    SPACE_AND_PAUSE("space_and_pause", "스페이스 + 입력 멈춤 시 자동 (추천)"),
    PUNCTUATION_AND_PAUSE("punct_and_pause", "문장 끝(. ? ! ,) + 입력 멈춤 시 자동"),
    MANUAL_ONLY("manual_only", "수동 버튼(✨) 누를 때만 교정");

    companion object {
        fun fromId(id: String?): TriggerMode =
            entries.firstOrNull { it.id == id } ?: SPACE_AND_PAUSE
    }
}

enum class CorrectionStyle(val id: String, val label: String) {
    TYPO_AND_SPACING("typo_and_spacing", "오타·띄어쓰기만 깔끔하게 (말투 유지)"),
    NATURAL_POLISH("natural_polish", "맞춤법 + 자연스러운 어미 보정");

    companion object {
        fun fromId(id: String?): CorrectionStyle =
            entries.firstOrNull { it.id == id } ?: TYPO_AND_SPACING
    }
}

data class GeminiModelOption(
    val id: String,
    val label: String,
    val thinkingLevel: String
)

object Prefs {
    private const val PREF_NAME = "barokey_prefs"

    private const val KEY_API_KEY = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val KEY_AUTO_ENABLED = "auto_correct_enabled"
    private const val KEY_TRIGGER_MODE = "trigger_mode"
    private const val KEY_PAUSE_MS = "pause_delay_ms"
    private const val KEY_STYLE = "correction_style"
    private const val KEY_HAPTIC = "haptic_enabled"
    private const val KEY_HEIGHT_LARGE = "keyboard_height_large"

    val MODEL_OPTIONS = listOf(
        GeminiModelOption("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite (초고속 · 기본 추천)", "minimal"),
        GeminiModelOption("gemini-helium", "Gemini Helium (최신 · 고품질 균형)", "low"),
        GeminiModelOption("gemini-3.1-flash-lite", "Gemini 3.1 Flash-Lite (초경량)", "minimal")
    )

    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun getApiKey(context: Context): String =
        prefs(context).getString(KEY_API_KEY, "")?.trim().orEmpty()

    fun setApiKey(context: Context, value: String) {
        prefs(context).edit().putString(KEY_API_KEY, value.trim()).apply()
    }

    fun getModel(context: Context): String =
        prefs(context).getString(KEY_MODEL, DEFAULT_MODEL)?.trim().orEmpty()
            .ifEmpty { DEFAULT_MODEL }

    fun setModel(context: Context, value: String) {
        prefs(context).edit().putString(KEY_MODEL, value.trim().ifEmpty { DEFAULT_MODEL }).apply()
    }

    fun getThinkingLevelForModel(modelId: String): String {
        val known = MODEL_OPTIONS.firstOrNull { it.id == modelId }
        if (known != null) return known.thinkingLevel
        return if (modelId.contains("lite", ignoreCase = true) || modelId.contains("3.6")) {
            "minimal"
        } else {
            "low"
        }
    }

    fun isAutoCorrectEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_ENABLED, true)

    fun setAutoCorrectEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_ENABLED, enabled).apply()
    }

    fun getTriggerMode(context: Context): TriggerMode =
        TriggerMode.fromId(prefs(context).getString(KEY_TRIGGER_MODE, TriggerMode.SPACE_AND_PAUSE.id))

    fun setTriggerMode(context: Context, mode: TriggerMode) {
        prefs(context).edit().putString(KEY_TRIGGER_MODE, mode.id).apply()
    }

    fun getPauseDelayMs(context: Context): Long =
        prefs(context).getLong(KEY_PAUSE_MS, 650L).coerceIn(350L, 2000L)

    fun setPauseDelayMs(context: Context, ms: Long) {
        prefs(context).edit().putLong(KEY_PAUSE_MS, ms.coerceIn(350L, 2000L)).apply()
    }

    fun getCorrectionStyle(context: Context): CorrectionStyle =
        CorrectionStyle.fromId(prefs(context).getString(KEY_STYLE, CorrectionStyle.TYPO_AND_SPACING.id))

    fun setCorrectionStyle(context: Context, style: CorrectionStyle) {
        prefs(context).edit().putString(KEY_STYLE, style.id).apply()
    }

    fun isHapticEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HAPTIC, true)

    fun setHapticEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HAPTIC, enabled).apply()
    }

    fun isLargeHeight(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HEIGHT_LARGE, false)

    fun setLargeHeight(context: Context, large: Boolean) {
        prefs(context).edit().putBoolean(KEY_HEIGHT_LARGE, large).apply()
    }

    private const val KEY_REPLY_SUGGESTIONS = "reply_suggestions_enabled"

    fun isReplySuggestionsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_REPLY_SUGGESTIONS, true)

    fun setReplySuggestionsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_REPLY_SUGGESTIONS, enabled).apply()
    }

    private const val KEY_BOOKMARKS = "saved_bookmarks_json"

    fun getBookmarks(context: Context): List<String> =
        BookmarkCodec.decode(prefs(context).getString(KEY_BOOKMARKS, null))

    fun addBookmark(context: Context, text: String): Boolean {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return false
        val updated = BookmarkCodec.addFront(getBookmarks(context), cleaned)
        prefs(context).edit().putString(KEY_BOOKMARKS, BookmarkCodec.encode(updated)).apply()
        return true
    }

    fun removeBookmark(context: Context, index: Int) {
        val updated = BookmarkCodec.removeAt(getBookmarks(context), index)
        prefs(context).edit().putString(KEY_BOOKMARKS, BookmarkCodec.encode(updated)).apply()
    }

    private const val KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms"
    private const val KEY_LATEST_VERSION_CODE = "latest_version_code"
    private const val KEY_LATEST_VERSION_NAME = "latest_version_name"

    fun getLastUpdateCheckMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_UPDATE_CHECK_MS, 0L)

    fun setLastUpdateCheckMs(context: Context, ms: Long) {
        prefs(context).edit().putLong(KEY_LAST_UPDATE_CHECK_MS, ms).apply()
    }

    fun getCachedLatestVersionCode(context: Context): Int =
        prefs(context).getInt(KEY_LATEST_VERSION_CODE, 0)

    fun getCachedLatestVersionName(context: Context): String =
        prefs(context).getString(KEY_LATEST_VERSION_NAME, "").orEmpty()

    fun setCachedLatestVersion(context: Context, versionCode: Int, versionName: String) {
        prefs(context).edit()
            .putInt(KEY_LATEST_VERSION_CODE, versionCode)
            .putString(KEY_LATEST_VERSION_NAME, versionName)
            .apply()
    }
}
