package com.oasisreader.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.InputStream
import java.text.Normalizer

/**
 * 109: what a metadata file beside a book says (the 윌라 export): title, author, isbn or
 * content_id, series_name, cover_url, file_name. Read loosely — unknown and missing keys are
 * fine, blank is the same as missing, and a broken file says nothing at all.
 * [audio]: the file says it describes an audiobook (shyni.audiobook and the like): its
 * "schema", "type", "format" or "content_type" is "audio" or has "audiobook" in it.
 */
data class BookMeta(
    val title: String? = null,
    val author: String? = null,
    val identifier: String? = null,
    val series: String? = null,
    val coverUrl: String? = null,
    val fileName: String? = null,
    val audio: Boolean = false,
) {
    companion object {
        private val KIND_KEYS = listOf("schema", "type", "format", "content_type")
        private fun saysAudio(value: String): Boolean {
            val v = value.lowercase().replace("-", "").replace("_", "")
            return v == "audio" || "audiobook" in v
        }

        fun parse(text: String): BookMeta? {
            val o = runCatching { Json.parseToJsonElement(text.removePrefix("﻿")) as? JsonObject }.getOrNull() ?: return null
            fun str(key: String): String? = when (val v = o[key]) {
                is JsonPrimitive -> v.contentOrNull
                is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } }.joinToString(", ")
                else -> null
            }?.trim()?.ifEmpty { null }
            return BookMeta(
                title = str("title"), author = str("author"), identifier = str("isbn") ?: str("content_id"),
                series = str("series_name"), coverUrl = str("cover_url"), fileName = str("file_name"),
                audio = KIND_KEYS.any { str(it)?.let(::saysAudio) == true },
            )
        }
    }
}

/** The files beside one book: names, paths or document ids, whatever its folder is read with. */
@Serializable
data class Sidecar(val json: String? = null, val image: String? = null)

/** A sidecar still to be applied to a 서재 book; [series]: it was added with 컬렉션 turned on. */
@Serializable
data class PendingMeta(val sidecar: Sidecar, val series: Boolean = false)

/**
 * Pairing books with their sidecars inside one folder. A book's metadata file is the first of
 * 책.json, metadata.json, meta.json. The two shared names go to a book only when their
 * "file_name" is the book's — or, in a folder with a single book, when they name no file — and
 * never when they describe an audiobook. Its picture is 책.jpg (.jpeg · .png), or, for the
 * single book of a folder paired through a shared name, cover.jpg (.jpeg · .png).
 */
object Sidecars {
    const val MAX_JSON = 1024 * 1024
    const val MAX_IMAGE = 15 * 1024 * 1024
    private val BOOK_EXT = setOf("epub", "txt", "pdf", "cbz", "zip")
    private val SHARED_JSON = listOf("metadata.json", "meta.json")
    private val IMAGE_EXT = listOf("jpg", "jpeg", "png")

    private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    /** Is there anything in a folder with these [files] that could be a sidecar? */
    fun any(files: List<String>) = files.any { ext(it) == "json" || ext(it) in IMAGE_EXT }

    private fun key(name: String) = Normalizer.normalize(name, Normalizer.Form.NFC).lowercase()

    /**
     * For each of [books] (file names) that has one: its sidecar among [files] — every file
     * name of that folder, the books included (they tell how many it holds). [textOf] reads a
     * json; it is asked only about metadata.json and meta.json, once each, and only when a book
     * has no json of its own name.
     */
    fun match(books: List<String>, files: List<String>, textOf: (String) -> String?): Map<String, Sidecar> {
        val exact = files.toHashSet()
        val loose = HashMap<String, String>()
        files.sorted().forEach { loose.putIfAbsent(key(it), it) }
        fun find(wanted: String) = if (wanted in exact) wanted else loose[key(wanted)]
        fun stem(name: String) = name.substringBeforeLast('.')
        fun picture(base: String) = IMAGE_EXT.firstNotNullOfOrNull { find("$base.$it") }

        val folderBooks = files.filter { ext(it) in BOOK_EXT }
        val single = folderBooks.size == 1
        val read = HashMap<String, BookMeta?>()
        fun meta(json: String): BookMeta? {
            if (json !in read) read[json] = textOf(json)?.let(BookMeta::parse)
            return read[json]
        }
        /** metadata.json, then meta.json: the first that is this book's. */
        fun shared(book: String): String? = SHARED_JSON.firstNotNullOfOrNull { wanted ->
            val json = find(wanted) ?: return@firstNotNullOfOrNull null
            // a book called "metadata" keeps its own json to itself
            if (folderBooks.any { it != book && key(stem(it)) == key(stem(json)) }) return@firstNotNullOfOrNull null
            val m = meta(json)?.takeIf { !it.audio } ?: return@firstNotNullOfOrNull null
            val named = m.fileName?.let { key(it.substringAfterLast('/')) }
            json.takeIf { if (named == null) single else named == key(book) }
        }

        val out = LinkedHashMap<String, Sidecar>()
        for (book in books) {
            val own = find(stem(book) + ".json")
            val other = if (own == null) shared(book) else null
            val json = own ?: other
            val image = picture(stem(book)) ?: if (other != null && single) picture("cover") else null
            if (json != null || image != null) out[book] = Sidecar(json, image)
        }
        return out
    }

    /** All of [input], or null when it is longer than [max]. */
    fun readAtMost(input: InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) return null
            out.write(buf, 0, n)
        }
    }
}
