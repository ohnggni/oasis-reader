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

    override val viewTabs get() = false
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

    override suspend fun series(libraryId: String?, q: String?, sort: String, page: Int, format: String?): MetaPage<MetaSeries> =
        withContext(Dispatchers.IO) {
            val body = Http.json.encodeToString(KavitaFilter.serializer(), KavitaMapping.filter(libraryId, q, sort))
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
        call(Request.Builder().url(url).build()) { it.body!!.bytes() }
    }

    companion object { const val PAGE = 50 }
}
