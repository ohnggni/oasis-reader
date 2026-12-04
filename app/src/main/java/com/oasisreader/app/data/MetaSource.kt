package com.oasisreader.app.data

import android.content.Context

/**
 * One choice of the 🔖 chip beyond the libraries (133, 134): a list of the server (on deck, want to
 * read), a saved filter, a collection, or — only for a moment, from a series' details — everything by
 * one writer, publisher, genre or tag. Only Kavita has them. [scope] is what travels as the
 * "libraryId" of a list request: the choice, and the libraries it is laid over.
 */
data class MetaPick(val kind: Kind, val id: Int, val name: String) {
    enum class Kind(val key: String, val icon: String, val temporary: Boolean = false) {
        ONDECK("ondeck", "▶"), WANT("want", "⭐"), FILTER("filter", "🔖"), COLLECTION("collection", "🔖"),
        WRITER("writer", "✍️", true), PUBLISHER("publisher", "🏢", true), GENRE("genre", "🏷", true), TAG("tag", "🏷", true),
    }

    val param: String get() = "${kind.key}:$id"

    /** As kept in the preferences: the name too, so the chip has it before the server answers. */
    fun stored(): String = "$param:$name"

    companion object {
        /** The choice in a list request's libraryId ("filter:12", "want:0|1,4") or a stored one; null: only libraries. */
        fun parse(s: String?): MetaPick? {
            val p = s?.substringBefore('|')?.split(':', limit = 3) ?: return null
            val kind = Kind.entries.firstOrNull { it.key == p[0] } ?: return null
            val id = p.getOrNull(1)?.toIntOrNull() ?: return null
            return MetaPick(kind, id, p.getOrNull(2).orEmpty())
        }

        /** The libraryId of a request: [libs] ("3" or "3,5"; null: all) with the [pick] laid over them. */
        fun scope(pick: MetaPick?, libs: String?): String? = if (pick == null) libs else pick.param + "|" + libs.orEmpty()

        /** The libraries in a [scope]; null: all of them. */
        fun libsOf(scope: String?): String? =
            (if (scope != null && '|' in scope) scope.substringAfter('|') else if (parse(scope) == null) scope else null)
                ?.ifBlank { null }
    }
}

/** A name with the number the server knows it by (to look for what shares it). */
data class MetaName(val id: Int, val name: String)

/** The details of a series for its card (134); empty parts are left out. */
data class MetaSeriesInfo(
    val summary: String? = null,
    val writers: List<MetaName> = emptyList(),
    val publishers: List<MetaName> = emptyList(),
    val genres: List<MetaName> = emptyList(),
    val tags: List<MetaName> = emptyList(),
    val year: Int? = null,
    val status: String? = null,
)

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
    suspend fun series(libraryId: String?, q: String?, sort: String, page: Int, format: String? = null, field: String? = null): MetaPage<MetaSeries>

    /** Volumes found by a search, across series. */
    suspend fun books(libraryId: String?, q: String?, sort: String, page: Int, limit: Int, format: String? = null): MetaPage<MetaBook>

    /** The volumes of one series; [seriesId] for a source that numbers them. */
    suspend fun seriesBooks(libraryId: String?, series: String, seriesId: Long? = null, format: String? = null): List<MetaBook>

    suspend fun book(id: Long): MetaBook

    /** What a series says about itself (134); null for a source that has none. */
    suspend fun seriesInfo(seriesId: Long): MetaSeriesInfo? = null

    /** Searchable in more than the title (134)? */
    val searchFields: Boolean get() = false

    fun downloadUrl(b: MetaBook): String?

    /** The cover's address when it is known at once, from what the list gave or from before. */
    fun knownCover(context: Context, path: String?, bookId: Long?): String?

    /** Looks for the cover of a book that came without one; null: there is none. */
    suspend fun findCover(context: Context, bookId: Long, name: String): String?

    suspend fun coverBytes(url: String): ByteArray
}
