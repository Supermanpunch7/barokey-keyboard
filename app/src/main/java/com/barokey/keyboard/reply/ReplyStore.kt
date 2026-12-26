package com.barokey.keyboard.reply

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors

/** Learned replies stay on this phone: the file is excluded from backups and never uploaded. */
object ReplyStore {

    private val writer = Executors.newSingleThreadExecutor()
    private var cached: List<LearnedReply>? = null

    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "learned_replies.json"))

    @Synchronized
    private fun known(context: Context): List<LearnedReply> = cached ?: try {
        ReplyPredictor.decode(file(context).readFully().toString(Charsets.UTF_8))
    } catch (_: java.io.IOException) {
        emptyList()
    }.also { cached = it }

    fun suggest(context: Context, draft: String): List<String> =
        ReplyPredictor.suggest(known(context), draft, System.currentTimeMillis())

    fun learn(context: Context, text: String) =
        update(context) { ReplyPredictor.learn(it, text, System.currentTimeMillis()) }

    fun forget(context: Context, text: String) = update(context) { known -> known.filterNot { it.text == text } }

    fun clear(context: Context) = update(context) { emptyList() }

    @Synchronized
    private fun update(context: Context, change: (List<LearnedReply>) -> List<LearnedReply>) {
        val old = known(context)
        val new = change(old)
        if (new == old) return
        cached = new
        val target = file(context.applicationContext)
        writer.execute {
            var stream: java.io.FileOutputStream? = null
            try {
                stream = target.startWrite()
                stream.write(ReplyPredictor.encode(new).toByteArray())
                target.finishWrite(stream)
            } catch (_: java.io.IOException) {
                target.failWrite(stream)
            }
        }
    }
}
