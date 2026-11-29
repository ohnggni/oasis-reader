package com.oasisreader.app.ai

import com.oasisreader.app.data.writeTextAtomic
import java.io.File

/**
 * Summaries kept on the phone: filesDir/ai/<bookId>/sum_<spine>.txt, the model's name on the
 * first line and the summary after it. [com.oasisreader.app.data.BookStore.delete] removes a
 * book's folder with the book.
 */
class SummaryCache(private val filesDir: File) {
    data class Saved(val model: String, val text: String)

    fun dir(bookId: String) = File(filesDir, "ai/$bookId")
    private fun file(bookId: String, spine: Int) = File(dir(bookId), "sum_$spine.txt")

    fun read(bookId: String, spine: Int): Saved? {
        val raw = runCatching { file(bookId, spine).readText() }.getOrNull() ?: return null
        val cut = raw.indexOf('\n')
        if (cut < 0) return null
        val text = raw.substring(cut + 1)
        return if (text.isBlank()) null else Saved(raw.substring(0, cut), text)
    }

    fun write(bookId: String, spine: Int, saved: Saved) =
        file(bookId, spine).writeTextAtomic(saved.model.replace('\n', ' ') + "\n" + saved.text)

    fun forget(bookId: String) {
        dir(bookId).deleteRecursively()
    }
}
