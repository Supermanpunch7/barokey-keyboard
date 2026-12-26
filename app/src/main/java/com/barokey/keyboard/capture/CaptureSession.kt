package com.barokey.keyboard.capture

import android.content.Context
import java.io.File

/**
 * One capture, from the toolbar button to the image landing in the chat it was started from.
 * The keyboard, the capture service and the sketch screen all run in the same process.
 */
object CaptureSession {

    data class Pending(val file: File, val mime: String, val expiresAtMs: Long)

    private const val PENDING_TTL_MS = 10 * 60 * 1000L

    var targetPackage: String? = null
        private set
    private var acceptedMimes: List<String> = emptyList()
    private var pending: Pending? = null

    val targetAcceptsImages: Boolean
        get() = acceptedMimes.any { accepts(it, "image/png") || accepts(it, "image/jpeg") }

    /** PNG keeps screen text sharp; JPEG only when the app asks for it. */
    val outputMime: String
        get() = if (acceptedMimes.isEmpty() || acceptedMimes.any { accepts(it, "image/png") }) {
            "image/png"
        } else {
            "image/jpeg"
        }

    fun begin(packageName: String?, mimes: List<String>) {
        targetPackage = packageName
        acceptedMimes = mimes
        pending = null
    }

    fun setPending(file: File, mime: String) {
        pending = Pending(file, mime, System.currentTimeMillis() + PENDING_TTL_MS)
    }

    /** Hands out the image once, and only to the app the capture was started from. */
    fun takePendingFor(packageName: String?, mimes: List<String>): Pending? {
        val item = pending ?: return null
        if (System.currentTimeMillis() > item.expiresAtMs || !item.file.exists()) {
            pending = null
            return null
        }
        if (packageName == null || packageName != targetPackage) return null
        if (mimes.none { accepts(it, item.mime) }) return null
        pending = null
        return item
    }

    fun newFile(context: Context, name: String): File =
        File(File(context.cacheDir, "captures").apply { mkdirs() }, name)

    /** Screenshots can be private: keep none longer than the next capture. */
    fun clearOldFiles(context: Context) {
        File(context.cacheDir, "captures").listFiles()?.forEach { it.delete() }
    }

    internal fun accepts(pattern: String, mime: String): Boolean =
        pattern == mime || pattern == "*/*" ||
            (pattern.endsWith("/*") && mime.startsWith(pattern.dropLast(1)))
}
