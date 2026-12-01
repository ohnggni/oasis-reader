package com.oasisreader.app.meta

import com.oasisreader.app.data.MetaApi
import com.oasisreader.app.data.MetaSource
import com.oasisreader.app.data.Server
import com.oasisreader.app.data.ServerSettings

/** The [MetaSource] of a server, and of the server a received book came from. */
object MetaSources {
    fun of(server: Server): MetaSource = OasisMetaSource(MetaApi(server))

    /** The source that knows a book by the address it was received from, and its number there. */
    fun forDownload(settings: ServerSettings, url: String): Pair<MetaSource, Long>? {
        val (db, id) = MetaApi.idFromDownload(url) ?: return null
        val server = settings.forUrl(url)?.takeIf { it.metaUrl.isNotBlank() } ?: return null
        return OasisMetaSource(MetaApi(server, db)) to id
    }
}
