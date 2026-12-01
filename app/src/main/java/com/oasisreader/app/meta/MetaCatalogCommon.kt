package com.oasisreader.app.meta

import com.oasisreader.app.data.MetaSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.oasisreader.app.ui.RemoteCover

internal enum class SeriesSort(val label: String, val kind: com.oasisreader.app.ui.SortKind, val defaultDesc: Boolean) {
    DATE("올라온 날짜", com.oasisreader.app.ui.SortKind.DATE, true),
    ADDED("서버에 추가된 날짜", com.oasisreader.app.ui.SortKind.DATE, true),
    NAME("이름", com.oasisreader.app.ui.SortKind.TEXT, false);

    fun api(desc: Boolean): String = when (this) {
        DATE -> if (desc) "mtime_desc" else "mtime_asc"
        ADDED -> if (desc) "added_desc" else "added_asc"
        NAME -> if (desc) "name_desc" else "name"
    }
}

/** "2022-05-20T01:45:53Z" -> "2022.5.20" in local time */
internal fun metaDate(s: String?): String? {
    if (s.isNullOrBlank()) return null
    return runCatching {
        val d = java.time.Instant.parse(s).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        "${d.year}.${d.monthValue}.${d.dayOfMonth}"
    }.getOrNull()
}

/** 📖 book · 🖼️ comic · 📄 PDF, from the file format. */
internal fun formatEmoji(format: String?): String = when (format?.lowercase()) {
    "cbz", "zip", "cbr", "rar", "cb7", "7z" -> "🖼️"
    "pdf" -> "📄"
    null, "" -> "📦"
    else -> "📖"
}

internal fun mb(bytes: Long) = if (bytes <= 0) null else "%.0f MB".format(bytes / 1048576.0)


/** A series' or volume's cover, from the source: known at once, or looked for ([MetaSource.findCover]). */
@Composable
internal fun MetaCover(api: MetaSource, coverPath: String?, bookId: Long?, name: String, modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    val url by androidx.compose.runtime.produceState(api.knownCover(context, coverPath, bookId), coverPath, bookId) {
        if (value != null || bookId == null) return@produceState
        value = api.findCover(context, bookId, name)
    }
    RemoteCover(url, name, load = { api.coverBytes(it) }, modifier = modifier)
}

/** Where the series rows and tiles stand, for a source whose lists keep their place (119). */
internal class MetaPlace {
    val rows = androidx.compose.foundation.lazy.LazyListState()
    val tiles = androidx.compose.foundation.lazy.grid.LazyGridState()
}

/** What the list shows under a series: its volumes when the source counts them, and the date. */
internal fun seriesLine(s: com.oasisreader.app.data.MetaSeries, library: String? = null): String =
    listOfNotNull(library?.let { "📁 $it" }, s.bookCount.takeIf { it >= 0 }?.let { "${it}권" }, metaDate(s.latestMtime)).joinToString(" · ")

/** A list's key: the series' number when it has one (two may share a name), else category and name. */
internal fun seriesKey(s: com.oasisreader.app.data.MetaSeries): String =
    s.seriesId?.let { "#$it" } ?: (s.libraryId.toString() + "|" + s.seriesName)

internal val SERIES_TILE_STEPS = listOf(80, 96, 112, 130, 150, 176)
internal const val SERIES_TILE_DEFAULT = 112
