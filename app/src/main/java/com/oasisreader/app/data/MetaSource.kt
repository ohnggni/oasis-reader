package com.oasisreader.app.data

import android.content.Context

/**
 * One choice of the 📁 chip beyond the libraries (131): a saved filter or a collection of the
 * server. Only Kavita has them. [param] travels as the "libraryId" of a list request.
 */
data class MetaPick(val kind: Kind, val id: Int, val name: String) {
    enum class Kind(val key: String) { FILTER("filter"), COLLECTION("collection") }

    val param: String get() = "${kind.key}:$id"

    /** As kept in the preferences: the name too, so the chip has it before the server answers. */
    fun stored(): String = "$param:$name"

    companion object {
        /** A list request's libraryId ("filter:12", "collection:5") or a stored one; null: it is a library choice. */
        fun parse(s: String?): MetaPick? {
            val p = s?.split(':', limit = 3) ?: return null
            val kind = Kind.entries.firstOrNull { it.key == p[0] } ?: return null
            val id = p.getOrNull(1)?.toIntOrNull() ?: return null
            return MetaPick(kind, id, p.getOrNull(2).orEmpty())
        }
    }
}

/**
 * Where the organized catalog (libraries → series → volumes → details) comes from. The screens ask
 * only this; meta.MetaSources picks the implementation for a server.
 */
interface MetaSource {
    val server: Server

    // what the screens leave out, or add, for a source (120)
    val viewTabs: Boolean get() = true           // 📚 시리즈별 · 📂 폴더별 tabs; else a 📂 button in the top bar
    val searchesBooks: Boolean get() = true      // volumes can be searched across series (keywords too)
    val filtersFormats: Boolean get() = true
    val ordersBooks: Boolean get() = false       // seriesBooks comes in reading order already
    val keepsPlace: Boolean get() = false        // long lists: the scroller, and the place when come back to
    val authorMayBeWrong: Boolean get() = false
    val filterErrorHint: String? get() = null    // added to a failed list when several filters are on

    /** progress / dedupe key of a book */
    fun key(b: MetaBook): String

    suspend fun libraries(): List<MetaLibrary>

    /** Saved filters and collections to choose besides the libraries (131); none for most sources. */
    suspend fun picks(): List<MetaPick> = emptyList()

    /** [sort]: added_desc/asc · mtime_desc/asc · name / name_desc. */
    suspend fun series(libraryId: String?, q: String?, sort: String, page: Int, format: String? = null): MetaPage<MetaSeries>

    /** Volumes found by a search, across series. */
    suspend fun books(libraryId: String?, q: String?, sort: String, page: Int, limit: Int, format: String? = null): MetaPage<MetaBook>

    /** The volumes of one series; [seriesId] for a source that numbers them. */
    suspend fun seriesBooks(libraryId: String?, series: String, seriesId: Long? = null, format: String? = null): List<MetaBook>

    suspend fun book(id: Long): MetaBook

    fun downloadUrl(b: MetaBook): String?

    /** The cover's address when it is known at once, from what the list gave or from before. */
    fun knownCover(context: Context, path: String?, bookId: Long?): String?

    /** Looks for the cover of a book that came without one; null: there is none. */
    suspend fun findCover(context: Context, bookId: Long, name: String): String?

    suspend fun coverBytes(url: String): ByteArray
}
