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
 */
data class BookMeta(
    val title: String? = null,
    val author: String? = null,
    val identifier: String? = null,
    val series: String? = null,
    val coverUrl: String? = null,
    val fileName: String? = null,
) {
    companion object {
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
 * Pairing books with their sidecars inside one folder: 책.epub ↔ 책.json and 책.jpg (.jpeg ·
 * .png). A book with no json of its own name takes one whose "file_name" is the book's.
 */
object Sidecars {
    const val MAX_JSON = 1024 * 1024
    const val MAX_IMAGE = 15 * 1024 * 1024
    /** At most this many other json files of a folder are opened to look for "file_name". */
    private const val MAX_LOOKS = 300
    private val IMAGE_EXT = listOf("jpg", "jpeg", "png")

    private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()
    private fun isJson(name: String) = ext(name) == "json"

    /** Is there anything in a folder with these [files] that could be a sidecar? */
    fun any(files: List<String>) = files.any { isJson(it) || ext(it) in IMAGE_EXT }

    private fun key(name: String) = Normalizer.normalize(name, Normalizer.Form.NFC).lowercase()

    /**
     * For each of [books] (file names) that has one: its sidecar among [files] (the names in the
     * same folder). [fileNameIn] reads a json's "file_name"; it is asked only when a book has no
     * json of its own name, and never about a json named like a book or other file of the folder.
     */
    fun match(books: List<String>, files: List<String>, fileNameIn: (String) -> String?): Map<String, Sidecar> {
        val exact = files.toHashSet()
        val loose = HashMap<String, String>()
        files.sorted().forEach { loose.putIfAbsent(key(it), it) }
        fun find(wanted: String) = if (wanted in exact) wanted else loose[key(wanted)]

        val own = books.associateWith { find(it.substringBeforeLast('.') + ".json") }
        val taken = own.values.filterNotNull().toHashSet()
        val named: Map<String, String> by lazy {
            fun stem(name: String) = key(name.substringBeforeLast('.'))
            val others = files.filter { !isJson(it) && ext(it) !in IMAGE_EXT }.map(::stem).toHashSet()
            val out = HashMap<String, String>()
            files.filter { isJson(it) && it !in taken && stem(it) !in others }.sorted().take(MAX_LOOKS).forEach { json ->
                fileNameIn(json)?.let { out.putIfAbsent(key(it.substringAfterLast('/')), json) }
            }
            out
        }
        val out = LinkedHashMap<String, Sidecar>()
        for (book in books) {
            val base = book.substringBeforeLast('.')
            val json = own[book] ?: named[key(book)]
            val image = IMAGE_EXT.firstNotNullOfOrNull { find("$base.$it") }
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
