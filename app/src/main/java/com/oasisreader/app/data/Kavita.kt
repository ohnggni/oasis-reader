package com.oasisreader.app.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A Kavita server: what its addresses look like and how its Auth Key is kept out of everything
 * that is saved. The server entry keeps the plain address; the key sits in SecureStore (as the
 * entry's password). Kavita puts the key inside its OPDS links, so every address read from a feed
 * is kept with [KEY_MARK] in the key's place ([hide]) and gets the key back only in the request
 * itself ([reveal]) — the database, the queue, the favourites and the cover cache never see it.
 */
object Kavita {
    /** The kind of a server entry (Server.metaDb). */
    const val KIND = "kavita"

    /** Stands where the Auth Key goes. Plain letters, so it survives address parsing as it is. */
    const val KEY_MARK = "-kavita-key-"

    private val OPDS_KEY = Regex("""(?i)/api/opds/([^/?#]+)""")
    private val QUERY_KEY = Regex("""(?i)[?&]apiKey=([^&#]+)""")

    /** What was typed (the server's address, or its whole OPDS address) as the plain address. */
    fun baseAddress(typed: String): String {
        var a = typed.trim().substringBefore('#').substringBefore('?').trimEnd('/')
        val opds = a.lowercase().lastIndexOf("/api/opds")
        if (opds >= 0) a = a.substring(0, opds)
        if (a.lowercase().endsWith("/api")) a = a.dropLast(4)
        return a.trimEnd('/')
    }

    /** The key inside a pasted OPDS address, if there is one. */
    fun keyIn(typed: String): String? =
        (OPDS_KEY.find(typed)?.groupValues?.get(1) ?: QUERY_KEY.find(typed)?.groupValues?.get(1))?.takeIf { it != KEY_MARK }

    /** The OPDS catalog of the server, as it is saved. */
    fun opdsRoot(base: String) = "${base.trimEnd('/')}/api/opds/$KEY_MARK"

    /** Is [target] the server at [base] itself (the same host; http may have become https)? */
    fun sameSite(base: HttpUrl, target: HttpUrl): Boolean =
        base.host == target.host &&
            (base.scheme == target.scheme && base.port == target.port || !base.isHttps && target.isHttps)

    /** Is [url] one of this server's API addresses (its own path before /api/ included)? */
    fun owns(base: String, url: String): Boolean {
        val b = base.trimEnd('/').toHttpUrlOrNull() ?: return false
        val u = url.toHttpUrlOrNull() ?: return false
        if (!sameSite(b, u)) return false
        val under = b.encodedPath.trimEnd('/') + "/api/"
        return u.encodedPath.startsWith(under, ignoreCase = true)
    }

    fun hide(s: String, key: String): String = if (key.isEmpty()) s else s.replace(key, KEY_MARK, ignoreCase = true)

    /** The key put back, only into an address of the server itself. */
    fun reveal(url: String, base: String, key: String): String {
        if (!url.contains(KEY_MARK)) return url
        val b = base.toHttpUrlOrNull() ?: return url
        val u = url.toHttpUrlOrNull() ?: return url
        return if (sameSite(b, u)) url.replace(KEY_MARK, key) else url
    }

    /** The number of a chapter (one book) in the address it was received from: Download API or OPDS. */
    fun chapterFromDownload(url: String): Long? =
        (API_DOWNLOAD.find(url) ?: OPDS_DOWNLOAD.find(url))?.groupValues?.get(1)?.toLongOrNull()

    private val API_DOWNLOAD = Regex("""(?i)/api/download/chapter\?(?:[^#]*&)?chapterId=(\d+)""")
    private val OPDS_DOWNLOAD = Regex("""(?i)/api/opds/[^/]+/series/\d+/volume/\d+/chapter/(\d+)/download/""")

    /** progress / dedupe key of a book: the same from the 시리즈 screens and from the OPDS list */
    fun bookKey(serverId: String, chapterId: Long) = "kavita:$serverId:$chapterId"

    /**
     * An OPDS feed as it may be kept: no key anywhere, and ids that cannot be taken for another
     * server's (Kavita's are bare numbers).
     */
    fun hide(feed: OpdsFeed, serverId: String, key: String): OpdsFeed {
        fun h(s: String) = hide(s, key)
        return feed.copy(
            url = h(feed.url), title = h(feed.title), next = feed.next?.let(::h), searchHref = feed.searchHref?.let(::h),
            entries = feed.entries.map { e ->
                val acq = e.acquisitions.map { it.copy(href = h(it.href)) }
                val chapter = acq.firstNotNullOfOrNull { chapterFromDownload(it.href) }
                e.copy(
                    id = chapter?.let { bookKey(serverId, it) } ?: "kavita:$serverId:opds:${h(e.id)}",
                    title = h(e.title), summary = e.summary?.let(::h), thumb = e.thumb?.let(::h),
                    navHref = e.navHref?.let(::h), acquisitions = acq,
                )
            },
        )
    }

    fun errorText(code: Int, download: Boolean = false): String = when (code) {
        401 -> "Auth Key가 틀렸거나 만료되었습니다 (401)"
        403 -> if (download) "받기 권한이 없는 계정입니다 (403)" else "접근 권한이 없습니다 (403)"
        404 -> "Kavita에서 찾을 수 없습니다 (404)"
        else -> "Kavita 서버 오류 (${code})"
    }
}
