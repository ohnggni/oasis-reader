package com.oasisreader.app.data

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * 128: search inside a Kavita library from the 📂 폴더별 screen. Kavita's own OPDS search looks in every
 * library and stops at 15 hits, so the search goes to its API instead ([KavitaApi.series]) and
 * its answer is dressed as an OPDS feed: the screen then keeps it on its path like any folder
 * (back, places, rows / tiles, long lists as places). The step of the path is a made-up address,
 * [url], which [OpdsClient.fetch] answers. Plain data and text; no network here.
 */
object KavitaSearch {
    private const val SCHEME = "kavita-search:"

    /** What a search address asks: [library] null = every library; [page] counts from 1. */
    data class Query(val library: Int?, val text: String, val page: Int = 1, val field: String? = null)

    fun url(q: Query): String =
        SCHEME + "?" + listOfNotNull(
            q.library?.let { "lib=$it" },
            "q=" + URLEncoder.encode(q.text, "UTF-8").replace("+", "%20"),
            "page=${q.page}",
            q.field?.takeIf { it != KavitaMapping.BY_TITLE }?.let { "by=" + URLEncoder.encode(it, "UTF-8") },
        ).joinToString("&")

    /** The query of a search address; null for any other address. */
    fun parse(url: String): Query? {
        if (!url.startsWith(SCHEME)) return null
        val pairs = url.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val text = pairs["q"]?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.takeIf { it.isNotBlank() } ?: return null
        return Query(
            pairs["lib"]?.toIntOrNull(), text, pairs["page"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
            pairs["by"]?.takeIf { it.isNotBlank() },
        )
    }

    private val LIBRARY = Regex("""(?i)/libraries/(\d+)(?=[/?#]|$)""")

    /** The library of one OPDS address (…/libraries/3, with or without ?pageNumber=…); null for others. */
    fun libraryOf(url: String): Int? = LIBRARY.find(url)?.groupValues?.get(1)?.toIntOrNull()

    /** Where the path is inside a library: the innermost step that is one (its index), or null. */
    fun libraryStep(stack: List<String>): Int? = stack.indices.lastOrNull { libraryOf(stack[it]) != null }

    /** The OPDS folder of one series, as Kavita's OPDS lists its volumes. [opdsRoot]: Server.catalogUrl. */
    fun seriesFolder(opdsRoot: String, seriesId: Long) = opdsRoot.trimEnd('/') + "/series/$seriesId"

    /**
     * One page of the search as an OPDS feed. A series is a folder (navHref); outside a library each
     * says which one it is in ("📁 책"). [pageSize]: what the API sends per page, for the places.
     */
    fun feed(q: Query, page: MetaPage<MetaSeries>, libraries: Map<Int, String>, opdsRoot: String, pageSize: Int): OpdsFeed {
        val entries = page.items.mapNotNull { s ->
            val id = s.seriesId ?: return@mapNotNull null
            OpdsEntry(
                id = "kavita-series:$id", title = s.seriesName,
                author = if (q.library == null) libraries[s.libraryId]?.let { "📁 $it" } else null,
                thumb = s.coverUrl, navHref = seriesFolder(opdsRoot, id), updated = s.latestMtime,
            )
        }
        return OpdsFeed(
            url = url(q), title = "검색: ${q.text}", entries = entries,
            next = if (page.hasMore) url(q.copy(page = q.page + 1)) else null,
            totalResults = page.total, itemsPerPage = pageSize,
        )
    }
}
