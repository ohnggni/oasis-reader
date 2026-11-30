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
    /** Korean (the first) keeps the old name, so the summaries made before stay; another language has its own. */
    private fun file(bookId: String, spine: Int, lang: TranslateLang) =
        File(dir(bookId), if (lang == TranslateLang.KO) "sum_$spine.txt" else "sum_${lang.code}_$spine.txt")

    fun read(bookId: String, spine: Int, lang: TranslateLang = TranslateLang.DEFAULT): Saved? {
        val raw = runCatching { file(bookId, spine, lang).readText() }.getOrNull() ?: return null
        val cut = raw.indexOf('\n')
        if (cut < 0) return null
        val text = raw.substring(cut + 1)
        return if (text.isBlank()) null else Saved(raw.substring(0, cut), text)
    }

    fun write(bookId: String, spine: Int, saved: Saved, lang: TranslateLang = TranslateLang.DEFAULT) =
        file(bookId, spine, lang).writeTextAtomic(saved.model.replace('\n', ' ') + "\n" + saved.text)

    fun forget(bookId: String) {
        dir(bookId).deleteRecursively()
    }
}
