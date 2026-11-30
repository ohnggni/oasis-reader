package com.oasisreader.app.ai

import com.oasisreader.app.data.writeTextAtomic
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 110: translations kept on the phone, filesDir/ai/<bookId>/tr_<lang>_<spine>.json — the
 * original paragraph ([ChapterTranslator.key]) → its translation. In the same folder as the
 * summaries, so [SummaryCache.forget] (a book deleted) takes them too.
 */
class TranslationCache(private val filesDir: File) {
    @Serializable
    data class Saved(val model: String, val lang: String, val items: Map<String, String>)

    private val json = Json { ignoreUnknownKeys = true }

    private fun file(bookId: String, lang: String, spine: Int) = File(filesDir, "ai/$bookId/tr_${lang}_$spine.json")

    fun read(bookId: String, spine: Int, lang: String = TranslateLang.DEFAULT.code): Saved? {
        val raw = runCatching { file(bookId, lang, spine).readText() }.getOrNull() ?: return null
        return runCatching { json.decodeFromString(Saved.serializer(), raw) }.getOrNull()?.takeIf { it.lang == lang }
    }

    /** [items] added to what is kept (a new translation of the same paragraph wins). */
    fun add(bookId: String, spine: Int, model: String, items: Map<String, String>, lang: String = TranslateLang.DEFAULT.code): Saved {
        val old = read(bookId, spine, lang)?.items.orEmpty()
        val saved = Saved(model, lang, old + items)
        val f = file(bookId, lang, spine)
        f.parentFile?.mkdirs()
        f.writeTextAtomic(json.encodeToString(Saved.serializer(), saved))
        return saved
    }

    /** 다시 번역: the chapter's translations are dropped (made anew with the model chosen now). */
    fun remove(bookId: String, spine: Int, lang: String = TranslateLang.DEFAULT.code) {
        file(bookId, lang, spine).delete()
    }

    /** Whether every paragraph of [paras] has its translation. */
    fun complete(saved: Saved?, paras: List<String>): Boolean = saved != null && paras.all { it in saved.items }
}
