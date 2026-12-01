package com.oasisreader.app.data

import android.content.Context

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
