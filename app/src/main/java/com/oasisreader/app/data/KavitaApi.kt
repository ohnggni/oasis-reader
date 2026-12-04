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
     * The Series filters and the collections. A server without them (an older Kavita: 401 / 404)
     * has just none; only a network failure is thrown. The first filter is decoded once as a test:
     * when that fails, the filters are left out.
     */
    override suspend fun picks(): List<MetaPick> {
        val filters = try {
            get(ListSerializer(KavitaSmartFilter.serializer()), "/api/Filter").also { l ->
                rawFilters = l; decodedFilters.clear()
                KavitaMapping.smartFilters(l).firstOrNull()?.let { decodeFilter(it.id) }
            }.let(KavitaMapping::smartFilters)
        } catch (e: HttpException) { rawFilters = emptyList(); emptyList() }
        val collections = try {
            KavitaMapping.collections(get(ListSerializer(KavitaCollection.serializer()), "/api/Collection"))
        } catch (e: HttpException) { emptyList() }
        return filters + collections
    }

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

    override suspend fun series(libraryId: String?, q: String?, sort: String, page: Int, format: String?): MetaPage<MetaSeries> {
        val pick = MetaPick.parse(libraryId)
        val smart = if (pick?.kind == MetaPick.Kind.FILTER) decodeFilter(pick.id) else null
        val widened = KavitaMapping.widensSearch(libraryId, q, smart)
        val r = seriesPage(KavitaMapping.filter(libraryId, q, sort, smart), page)
        return if (widened) r.copy(note = "「${rawFilters.firstOrNull { it.id == pick?.id }?.name.orEmpty()}」 필터는 ‘또는’ 조건이라 모든 시리즈에서 찾았습니다") else r
    }

    private suspend fun seriesPage(filter: KavitaFilter, page: Int): MetaPage<MetaSeries> =
        withContext(Dispatchers.IO) {
            val body = Http.json.encodeToString(KavitaFilter.serializer(), filter)
            val request = Request.Builder()
                .url(address("/api/Series/all-v2", mapOf("PageNumber" to page, "PageSize" to PAGE)))
                .header("Accept", "application/json")
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            call(request) { r ->
                val items = decode(ListSerializer(KavitaSeries.serializer()), r.body!!.string())
                KavitaMapping.page(base, items, r.header("Pagination"), page, PAGE)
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
