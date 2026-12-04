package com.oasisreader.app.meta

import android.content.Context
import com.oasisreader.app.data.MetaApi
import com.oasisreader.app.data.MetaBook
import com.oasisreader.app.data.MetaLibrary
import com.oasisreader.app.data.MetaPage
import com.oasisreader.app.data.MetaSeries
import com.oasisreader.app.data.MetaSource
import com.oasisreader.app.data.OpdsClient
import com.oasisreader.app.data.Server

/**
 * oasis-meta ([MetaApi]) as a [MetaSource]. Covers: its cover_url when given, otherwise bookoasis's
 * own thumbnail, found once through an OPDS search (CoverResolver) and remembered.
 */
class OasisMetaSource(private val api: MetaApi) : MetaSource {
    private val opds = OpdsClient(api.server)

    override val server: Server get() = api.server
    override val authorMayBeWrong get() = true
    override val filterErrorHint get() = "(여러 카테고리·형식 필터는 서버의 oasis-meta 최신 버전이 필요합니다)"
    override fun key(b: MetaBook) = api.key(b)
    override suspend fun libraries(): List<MetaLibrary> = api.libraries()
    override suspend fun series(libraryId: String?, q: String?, sort: String, page: Int, format: String?, field: String?): MetaPage<MetaSeries> =
        api.series(libraryId, q, sort, page, format = format)
    override suspend fun books(libraryId: String?, q: String?, sort: String, page: Int, limit: Int, format: String?): MetaPage<MetaBook> =
        api.books(libraryId, null, q, sort, page, limit, format)
    override suspend fun seriesBooks(libraryId: String?, series: String, seriesId: Long?, format: String?): List<MetaBook> =
        api.books(libraryId, series, null, "title", 1, 500, format = format).items
    override suspend fun book(id: Long): MetaBook = api.book(id)
    override fun downloadUrl(b: MetaBook): String? = api.downloadUrl(b)
    override fun knownCover(context: Context, path: String?, bookId: Long?): String? =
        api.absolute(path) ?: bookId?.let { CoverResolver.cached(context, api.db, it) }
    override suspend fun findCover(context: Context, bookId: Long, name: String): String? =
        CoverResolver.resolve(context, api.server, api.db, bookId, name)
    override suspend fun coverBytes(url: String): ByteArray = opds.bytes(url)
}
