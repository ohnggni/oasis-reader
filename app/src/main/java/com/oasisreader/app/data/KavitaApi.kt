package com.oasisreader.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/**
 * Requests to a Kavita server: the Auth Key goes in the x-api-key header, only to the server
 * itself (also after redirects). An older Kavita answers 401 to that: then the key is traded once
 * for a token (Plugin/authenticate) and the request is sent again with it.
 */
object KavitaHttp {
    const val HEADER = "x-api-key"

    fun client(base: String, key: String): OkHttpClient {
        val home = base.toHttpUrlOrNull()
        return Http.client.newBuilder()
            .addNetworkInterceptor { chain ->
                val r = chain.request()
                val b = r.newBuilder().removeHeader(HEADER)
                if (home != null && Kavita.sameSite(home, r.url)) b.header(HEADER, key) else b.removeHeader("Authorization")
                chain.proceed(b.build())
            }
            .authenticator { _, response ->
                val r = response.request
                if (home == null || !Kavita.sameSite(home, r.url) || r.header("Authorization") != null) null
                else token(base, key)?.let { r.newBuilder().header("Authorization", "Bearer $it").build() }
            }
            .build()
    }

    private fun token(base: String, key: String): String? = runCatching {
        val url = (base.trimEnd('/') + "/api/Plugin/authenticate").toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("apiKey", key).addQueryParameter("pluginName", "OGReader").build()
        Http.client.newCall(Request.Builder().url(url).post(ByteArray(0).toRequestBody()).build()).execute().use { r ->
            if (!r.isSuccessful) return@use null
            val o = Http.json.parseToJsonElement(r.body!!.string()) as? JsonObject
            (o?.get("token") as? JsonPrimitive)?.takeIf { it.isString }?.content
        }
    }.getOrNull()
}

/** Kavita's own REST API as the organized catalog's source (no meta sidecar needed). */
class KavitaApi(override val server: Server) : MetaSource {
    private val base = server.url.trim().trimEnd('/')
    private val http by lazy { KavitaHttp.client(base, server.password) }

    override val searchesBooks get() = false
    override val filtersFormats get() = false
    override val ordersBooks get() = true
    override val keepsPlace get() = true

    private fun address(path: String, params: Map<String, Any?> = emptyMap()) =
        (base + path).toHttpUrlOrNull()?.newBuilder()?.apply {
            params.forEach { (k, v) -> if (v != null) addQueryParameter(k, v.toString()) }
        }?.build() ?: throw IOException("Kavita 주소가 올바르지 않습니다")

    private fun <T> call(request: Request, read: (Response) -> T): T =
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw HttpException(r.code, Kavita.errorText(r.code))
            read(r)
        }

    private fun <T> decode(of: DeserializationStrategy<T>, body: String): T =
        try { Http.json.decodeFromString(of, body) } catch (e: IllegalArgumentException) {
            throw IOException("Kavita의 응답이 아닙니다 (주소를 확인하세요)")
        }

    private suspend fun <T> get(of: DeserializationStrategy<T>, path: String, params: Map<String, Any?> = emptyMap()): T =
        withContext(Dispatchers.IO) {
            call(Request.Builder().url(address(path, params)).header("Accept", "application/json").build()) { decode(of, it.body!!.string()) }
        }

    /** The server's version; also says whether the address and key are right. */
    suspend fun version(): String = withContext(Dispatchers.IO) {
        call(Request.Builder().url(address("/api/Plugin/version", mapOf("apiKey" to server.password))).build()) {
            KavitaMapping.version(it.body!!.string())
        }
    }

    override fun key(b: MetaBook) = Kavita.bookKey(server.id, b.id)

    override suspend fun libraries(): List<MetaLibrary> =
        get(ListSerializer(KavitaLibrary.serializer()), "/api/Library/libraries").map(KavitaMapping::library)

    private var rawFilters: List<KavitaSmartFilter> = emptyList()
    private val decodedFilters = java.util.concurrent.ConcurrentHashMap<Int, KavitaFilter>()

    /**
     * What the 🔖 chip offers: 이어 보기 and Want to Read (only when they have something), the Series
     * filters, the collections. A server without a part (an older Kavita: 401 / 404) has just none of
     * it; only a network failure is thrown. The first filter is decoded once as a test: when that
     * fails, the filters are left out.
     */
    override suspend fun picks(): List<MetaPick> {
        suspend fun has(path: String, body: String?): Boolean = try {
            val r = postSeries(path, emptyMap(), body, 1, 1)
            (r.total ?: r.items.size) > 0
        } catch (e: HttpException) { false }
        val lists = listOfNotNull(
            MetaPick(MetaPick.Kind.ONDECK, 0, "이어 보기").takeIf { has("/api/Series/on-deck", null) },
            MetaPick(MetaPick.Kind.WANT, 0, "Want to Read").takeIf { has("/api/want-to-read/v2", wantBody) },
        )
        val filters = try {
            get(ListSerializer(KavitaSmartFilter.serializer()), "/api/Filter").also { l ->
                rawFilters = l; decodedFilters.clear()
                KavitaMapping.smartFilters(l).firstOrNull()?.let { decodeFilter(it.id) }
            }.let(KavitaMapping::smartFilters)
        } catch (e: HttpException) { rawFilters = emptyList(); emptyList() }
        val collections = try {
            KavitaMapping.collections(get(ListSerializer(KavitaCollection.serializer()), "/api/Collection"))
        } catch (e: HttpException) { emptyList() }
        return lists + filters + collections
    }

    private val wantBody get() = Http.json.encodeToString(KavitaFilter.serializer(), KavitaMapping.filter(null, null, "name"))

    private suspend fun decodeFilter(id: Int): KavitaFilter {
        decodedFilters[id]?.let { return it }
        // a saved choice is listed before the filters were asked for
        if (rawFilters.isEmpty()) rawFilters = get(ListSerializer(KavitaSmartFilter.serializer()), "/api/Filter")
        val encoded = rawFilters.firstOrNull { it.id == id }?.filter
            ?: throw IOException("스마트 필터를 찾을 수 없습니다")
        val body = Http.json.encodeToString(KavitaDecodeRequest.serializer(), KavitaDecodeRequest(encoded))
        val d = withContext(Dispatchers.IO) {
            call(
                Request.Builder().url(address("/api/Filter/decode")).header("Accept", "application/json")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build(),
            ) { decode(KavitaDecoded.serializer(), it.body!!.string()) }
        }
        return KavitaMapping.decoded(d).also { decodedFilters[id] = it }
    }

    override val searchFields get() = true

    private var genreNames: List<MetaName>? = null
    private var tagNames: List<MetaName>? = null

    private suspend fun names(of: String): List<MetaName> {
        val path = if (of == KavitaMapping.BY_GENRE) "/api/Metadata/genres" else "/api/Metadata/tags"
        val cached = if (of == KavitaMapping.BY_GENRE) genreNames else tagNames
        cached?.let { return it }
        val l = get(ListSerializer(KavitaTag.serializer()), path)
            .mapNotNull { t -> t.title?.trim()?.ifEmpty { null }?.let { MetaName(t.id, it) } }
        if (of == KavitaMapping.BY_GENRE) genreNames = l else tagNames = l
        return l
    }

    /** The numbers of what [q] names in [field]; an older server without the API: null (the title is searched). */
    private suspend fun idsFor(field: String?, q: String): List<Int>? = try {
        when (field) {
            KavitaMapping.BY_GENRE, KavitaMapping.BY_TAG -> KavitaMapping.matchIds(names(field), q)
            else -> emptyList()
        }
    } catch (e: HttpException) { null }

    /**
     * The numbers of the persons [q] names. 0.9.2 made GET /api/Person/search admin-only (403 for the rest),
     * so a refusal asks POST /api/Person/all, which every account may. Throws when both are refused.
     */
    private suspend fun writerIds(q: String): List<Int> = try {
        get(ListSerializer(KavitaPerson.serializer()), "/api/Person/search", mapOf("queryString" to q.trim())).map { it.id }.distinct()
    } catch (e: HttpException) {
        val body = Http.json.encodeToString(KavitaPersonFilter.serializer(), KavitaMapping.personNameFilter(q))
        withContext(Dispatchers.IO) {
            call(
                Request.Builder().url(address("/api/Person/all", mapOf("PageNumber" to 1, "PageSize" to 50)))
                    .header("Accept", "application/json")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build(),
            ) { decode(ListSerializer(KavitaPerson.serializer()), it.body!!.string()).map { p -> p.id }.distinct() }
        }
    }

    override suspend fun series(libraryId: String?, q: String?, sort: String, page: Int, format: String?, field: String?): MetaPage<MetaSeries> {
        val pick = MetaPick.parse(libraryId)
        val smart = if (pick?.kind == MetaPick.Kind.FILTER) decodeFilter(pick.id) else null
        val text = q?.trim()?.ifEmpty { null }
        var by = field
        val search = if (text == null) null else {
            // a refused name lookup says so: falling back to the title would show books that only have the word in the title
            val ids = if (by == KavitaMapping.BY_WRITER) {
                try { writerIds(text) } catch (e: HttpException) {
                    return MetaPage(page = page, limit = PAGE, total = 0, note = "작가 검색을 할 수 없습니다 (서버 응답 ${e.status})")
                }
            } else idsFor(by, text)
            if (ids == null) by = null
            KavitaMapping.searchStatement(by, text, ids.orEmpty())
                ?: return MetaPage(page = page, limit = PAGE, total = 0, note = KavitaMapping.noMatch(by))
        }
        val widened = KavitaMapping.widensSearch(libraryId, text, smart)
        val filterName = rawFilters.firstOrNull { it.id == pick?.id }?.name.orEmpty()
        val note = when {
            widened && pick?.kind == MetaPick.Kind.ONDECK -> "이어 보기에서는 검색할 수 없어 모든 시리즈에서 찾았습니다"
            widened -> "「$filterName」 필터는 ‘또는’ 조건이라 모든 시리즈에서 찾았습니다"
            KavitaMapping.letsGoLibraries(libraryId, text, smart) -> "「$filterName」 필터는 ‘또는’ 조건이라 라이브러리 선택은 쓰지 않습니다"
            else -> null
        }
        val filter = KavitaMapping.filter(libraryId, text, sort, smart, search)
        val body = Http.json.encodeToString(KavitaFilter.serializer(), filter)
        val r = when {
            pick?.kind == MetaPick.Kind.ONDECK && !widened -> {
                val items = postSeries("/api/Series/on-deck", mapOf("libraryId" to KavitaMapping.onDeckLibrary(libraryId)), null, page, PAGE, libraryId)
                // several libraries: the server could not be asked for them together
                if (MetaPick.libsOf(libraryId)?.contains(',') == true) items.copy(total = null) else items
            }
            pick?.kind == MetaPick.Kind.WANT -> postSeries("/api/want-to-read/v2", emptyMap(), body, page, PAGE)
            else -> postSeries("/api/Series/all-v2", emptyMap(), body, page, PAGE)
        }
        return if (note != null) r.copy(note = note) else r
    }

    override suspend fun seriesInfo(seriesId: Long): MetaSeriesInfo? = about(seriesId)?.let(KavitaMapping::info)

    private suspend fun postSeries(
        path: String, params: Map<String, Any?>, body: String?, page: Int, size: Int, keepScope: String? = null,
    ): MetaPage<MetaSeries> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(address(path, params + mapOf("PageNumber" to page, "PageSize" to size)))
            .header("Accept", "application/json")
            .post((body ?: "").toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        call(request) { r ->
            val items = decode(ListSerializer(KavitaSeries.serializer()), r.body!!.string())
            KavitaMapping.page(base, if (keepScope != null) KavitaMapping.onDeckKeep(keepScope, items) else items, r.header("Pagination"), page, size)
        }
    }

    /** Kavita has no search over single volumes. */
    override suspend fun books(libraryId: String?, q: String?, sort: String, page: Int, limit: Int, format: String?) =
        MetaPage<MetaBook>()

    private suspend fun volumes(seriesId: Long) =
        get(ListSerializer(KavitaVolume.serializer()), "/api/Series/volumes", mapOf("seriesId" to seriesId))

    /** What the series says about itself; the books can be shown without it. */
    private suspend fun about(seriesId: Long): KavitaSeriesMetadata? =
        try { get(KavitaSeriesMetadata.serializer(), "/api/Series/metadata", mapOf("seriesId" to seriesId)) }
        catch (e: HttpException) { null }
        catch (e: IOException) { null }

    override suspend fun seriesBooks(libraryId: String?, series: String, seriesId: Long?, format: String?): List<MetaBook> {
        val id = seriesId ?: throw IOException("시리즈를 찾을 수 없습니다")
        return KavitaMapping.books(base, series, id, libraryId?.toIntOrNull() ?: 0, volumes(id), about(id))
    }

    override suspend fun book(id: Long): MetaBook {
        val s = get(KavitaSeries.serializer(), "/api/Search/series-for-chapter", mapOf("chapterId" to id))
        val name = s.name?.ifBlank { null } ?: "#${s.id}"
        return KavitaMapping.books(base, name, s.id, s.libraryId, volumes(s.id), about(s.id)).firstOrNull { it.id == id }
            ?: throw HttpException(404, Kavita.errorText(404))
    }

    override fun downloadUrl(b: MetaBook): String? = b.downloadPath?.let { base + it }

    override fun knownCover(context: Context, path: String?, bookId: Long?): String? = path

    override suspend fun findCover(context: Context, bookId: Long, name: String): String? = null

    override suspend fun coverBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
        call(Request.Builder().url(Kavita.reveal(url, base, server.password)).build()) { it.body!!.bytes() }
    }

    companion object { const val PAGE = 50 }
}
