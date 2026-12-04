package com.oasisreader.app.meta

import com.oasisreader.app.ui.WifiAsk
import com.oasisreader.app.data.BookStore
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import android.content.Context
import com.oasisreader.app.data.MetaPage
import com.oasisreader.app.data.MetaPick
import com.oasisreader.app.data.MetaSeries
import com.oasisreader.app.data.KavitaMapping
import com.oasisreader.app.data.MetaBook
import com.oasisreader.app.data.MetaSource
import com.oasisreader.app.ui.EmojiText
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import com.oasisreader.app.ui.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.oasisreader.app.data.Downloads
import com.oasisreader.app.data.Server
import com.oasisreader.app.data.db.AppDatabase
import kotlinx.coroutines.launch

/**
 * Fills the catalog list, a page at a time. MetaCatalogScreen owns (remembers) every state and
 * hands them in; a new one of these is made on each composition.
 */
internal class MetaPageLoader(
    private val api: MetaSource,
    private val libParam: String?,
    private val fmtParam: String?,
    private val seriesItems: SnapshotStateList<MetaSeries>,
    private val bookItems: SnapshotStateList<MetaBook>,
    libIdsState: State<Set<Int>>, fmtKeysState: State<Set<String>>, sortState: State<SeriesSort>,
    sortDescState: State<Boolean>, activeQueryState: State<String>, searchBooksState: State<Boolean>,
    pageState: MutableIntState, hasMoreState: MutableState<Boolean>, totalState: MutableState<Int?>,
    totalBooksState: MutableState<Int?>, loadingState: MutableState<Boolean>, errorState: MutableState<String?>,
    private val slots: PageSlots<MetaSeries>, private val slotsVersion: MutableIntState,
    sortTouchedState: State<Boolean>, searchFieldState: State<String>, private val noteState: MutableState<String?>,
    private val freshness: ListFreshness<MetaPage<MetaSeries>>,
) {
    private val sortTouched by sortTouchedState
    private val searchField by searchFieldState
    private val field: String? get() = searchField.takeIf { api.searchFields }
    private val libIds by libIdsState
    private val fmtKeys by fmtKeysState
    private val sort by sortState
    private val sortDesc by sortDescState
    private val activeQuery by activeQueryState
    private val searchBooks by searchBooksState
    private var page by pageState
    private var hasMore by hasMoreState
    private var total by totalState
    private var totalBooks by totalBooksState
    private var loading by loadingState
    private var error by errorState
    val isLoading: Boolean get() = loading

    /** The sort asked for: with a saved filter chosen and the sort chip not used, the filter's own. */
    private fun sortName() =
        if (MetaPick.parse(libParam)?.kind == MetaPick.Kind.FILTER && !sortTouched) KavitaMapping.SORT_OF_FILTER else sort.api(sortDesc)

    /** 121: page [p] of the series list into its places. False: it did not come. */
    suspend fun loadSlot(p: Int, epoch: Int): Boolean = try {
        val r = api.series(libParam, activeQuery.ifBlank { null }, sortName(), p, format = fmtParam, field = field)
        val ok = slots.put(p, epoch, r.items)
        if (ok) slotsVersion.intValue++
        ok
    } catch (e: kotlinx.coroutines.CancellationException) {
        slots.failed(p, epoch); throw e
    } catch (e: Exception) {
        slots.failed(p, epoch); false
    }

    /** The first page of a list that is made anew (also what 132 puts in place of an older one). */
    private fun showFirst(r: MetaPage<MetaSeries>) {
        seriesItems.clear(); slots.reset(); total = r.total; totalBooks = r.totalBooks; noteState.value = r.note
        freshness.reset(System.currentTimeMillis())
        if (r.total != null && r.hasMore && r.limit > 0) {
            // 121: the size is known: every place is on the list, the pages come as they are looked at
            slots.start(r.total, r.limit)
            slots.put(1, slots.epoch, r.items)
            slotsVersion.intValue++
            hasMore = false; page = 1
        } else {
            slotsVersion.intValue++
            seriesItems.addAll(r.items)
            hasMore = r.hasMore; page = 1
        }
    }

    /**
     * 132: asks for the first page again without disturbing the list. At the top ([atTop]) a changed
     * first page replaces the list; further down only the count is updated and the new page waits
     * for [applyPending]. False: nothing came (or the list was made anew meanwhile).
     */
    suspend fun refreshFirst(atTop: Boolean): Boolean {
        if (loading || (activeQuery.isNotBlank() && searchBooks)) return false
        val epoch = slots.epoch
        val r = try {
            api.series(libParam, activeQuery.ifBlank { null }, sortName(), 1, format = fmtParam, field = field)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { return false }
        if (epoch != slots.epoch || loading) return false
        val n = r.items.size
        val old = (if (slots.active) (0 until minOf(slots.size, n)).mapNotNull { slots.get(it) } else seriesItems.take(n)).map(::seriesKey)
        freshness.mark(System.currentTimeMillis())
        when (freshness.judge(old, r.items.map(::seriesKey), total, r.total, atTop)) {
            ListFreshness.Verdict.SAME -> {}
            ListFreshness.Verdict.REPLACE -> showFirst(r)
            ListFreshness.Verdict.DEFER -> { total = r.total; freshness.pending = r }
        }
        return true
    }

    /** 132: the reader is at the top again: the first page that waited goes on the list. True: it did. */
    fun applyPending(): Boolean {
        val r = freshness.pending ?: return false
        showFirst(r)
        return true
    }

    suspend fun loadPage(p: Int) {
        loading = true; error = null
        try {
            if (activeQuery.isNotBlank() && searchBooks) {
                val r = api.books(libParam, activeQuery, "mtime_desc", p, limit = 100, format = fmtParam)
                if (p == 1) { bookItems.clear(); slots.reset(); slotsVersion.intValue++; total = r.total; totalBooks = r.total; noteState.value = null }
                bookItems.addAll(r.items); hasMore = r.hasMore
            } else {
                val r = api.series(libParam, activeQuery.ifBlank { null }, sortName(), p, format = fmtParam, field = field)
                if (p == 1) { showFirst(r); return }
                slotsVersion.intValue++
                // a numbered series that moved between pages (new files meanwhile) is not listed twice
                val have = seriesItems.mapNotNullTo(HashSet()) { it.seriesId }
                seriesItems.addAll(r.items.filter { it.seriesId == null || it.seriesId !in have }); hasMore = r.hasMore
            }
            page = p
        } catch (e: Exception) {
            error = (e.message ?: e.javaClass.simpleName) +
                (api.filterErrorHint?.takeIf { libIds.size > 1 || fmtKeys.isNotEmpty() }?.let { "\n$it" } ?: "")
        } finally {
            loading = false
        }
    }
}

/**
 * 바로 읽기 · 서재에 담기 from the catalog. A new one on each composition, so it holds that
 * composition's 서재 sets.
 */
internal class MetaShelfActions(
    private val context: Context,
    private val app: Context,
    private val server: Server,
    private val api: MetaSource,
    private val scope: CoroutineScope,
    private val db: AppDatabase,
    private val store: BookStore,
    private val ownedSet: Set<String>,
    private val pinnedSet: Set<String>,
    private val onOpenBook: (String) -> Unit,
) {
    /** 바로 읽기: fetch into the cache and open (or just open). */
    fun readNow(b: MetaBook) {
        val href = api.downloadUrl(b) ?: return
        if (href in ownedSet) scope.launch { db.books().findBySource(null, href)?.let { onOpenBook(it.id) } }
        else WifiAsk.run(app) { mobile ->
            Downloads.startUrl(app, server, api.key(b), href, b.name, pinned = false, onDone = { onOpenBook(it.id) }, origin = com.oasisreader.app.data.BookOrigin.meta(server.id, b.seriesName, b.libraryId, b.seriesId), mobile = mobile)
        }
    }

    /** 서재에 담기 / 보관: keep for good (a cached book with its file still here is just marked). */
    fun keep(b: MetaBook) = keep(b, quiet = false, collectionId = null) { receive -> WifiAsk.run(app, receive = receive) }

    /** [ask]: how a download is started (103: asked about Wi-Fi once, by whoever calls). */
    private fun keep(b: MetaBook, quiet: Boolean, collectionId: String?, ask: ((Boolean) -> Unit) -> Unit) {
        val href = api.downloadUrl(b) ?: return
        fun receive() = ask { mobile ->
            Downloads.startUrl(app, server, api.key(b), href, b.name, collectionId = collectionId, origin = com.oasisreader.app.data.BookOrigin.meta(server.id, b.seriesName, b.libraryId, b.seriesId), mobile = mobile)
        }
        if (href in ownedSet) scope.launch {
            val book = db.books().findBySource(null, href) ?: return@launch
            if (store.hasFiles(book.id)) {
                db.books().setPinned(book.id, true)
                if (!quiet) android.widget.Toast.makeText(context, "서재에 보관합니다: ${book.title}", android.widget.Toast.LENGTH_SHORT).show()
                collectionId?.let { com.oasisreader.app.data.ShelfCollections.set(db, it, book.id, true) }
            } else receive()
        } else receive()
    }

    /** Would keeping [b] receive anything? */
    private suspend fun needsDownload(b: MetaBook): Boolean {
        val href = api.downloadUrl(b) ?: return false
        if (!b.readable || href in pinnedSet) return false
        if (href !in ownedSet) return true
        return db.books().findBySource(null, href)?.let { !store.hasFiles(it.id) } == true
    }

    /**
     * A whole series to the 서재: the missing books are kept, and with [collection] every book
     * of the series on the 서재 (kept now or before) goes on the 컬렉션 of that name.
     */
    fun keepSeries(list: List<MetaBook>, collection: String?) {
        scope.launch {
            // one question for the whole series (103)
            if (list.any { needsDownload(it) }) WifiAsk.run(app) { mobile -> receiveSeries(list, collection, mobile) }
            else receiveSeries(list, collection, false)
        }
    }

    private fun receiveSeries(list: List<MetaBook>, collection: String?, mobile: Boolean) {
        scope.launch {
            val col = collection?.let { com.oasisreader.app.data.ShelfCollections.findOrCreate(db, it) }
            var n = 0
            list.forEach { b ->
                val href = api.downloadUrl(b) ?: return@forEach
                if (!b.readable) return@forEach
                if (href !in pinnedSet) { keep(b, quiet = true, collectionId = col?.id) { receive -> receive(mobile) }; n++ }
                else if (col != null) db.books().findBySource(null, href)?.let { com.oasisreader.app.data.ShelfCollections.set(db, col.id, it.id, true) }
            }
            android.widget.Toast.makeText(
                context,
                (if (n > 0) "${n}권을 받습니다" else "모두 서재에 있습니다") + (col?.let { " · 📚 ${it.name}에 묶습니다" } ?: ""),
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun openOrDownload(b: MetaBook) {
        val href = api.downloadUrl(b) ?: return
        if (href in ownedSet) {
            scope.launch { db.books().findBySource(null, href)?.let { onOpenBook(it.id) } }
        } else {
            WifiAsk.run(app) { mobile ->
                Downloads.startUrl(app, server, api.key(b), href, b.name, origin = com.oasisreader.app.data.BookOrigin.meta(server.id, b.seriesName, b.libraryId, b.seriesId), mobile = mobile)
            }
        }
    }
}

/** "컬렉션으로 묶을까요?" before a whole series (or a range of it) is received. */
@Composable
internal fun MetaAskSeriesDialog(askSeriesState: MutableState<Triple<String, List<MetaBook>, String?>?>, actions: MetaShelfActions) {
    var askSeries by askSeriesState
    askSeries?.let { (name, list, range) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { askSeries = null },
            title = { EmojiText("📚 컬렉션으로 묶을까요?") },
            text = {
                Text(
                    if (range == null) "「$name」 시리즈의 책을 서재에 담으면서 같은 이름의 컬렉션으로 묶습니다. 이미 서재에 있는 이 시리즈의 책도 함께 묶습니다."
                    else "「$name」 시리즈의 $range ${list.size}권을 서재에 담으면서 같은 이름의 컬렉션으로 묶습니다. 이미 서재에 있는 같은 범위의 책도 함께 묶습니다.",
                )
            },
            confirmButton = { TextButton(onClick = { askSeries = null; actions.keepSeries(list, name) }) { Text("묶어서 받기") } },
            dismissButton = { TextButton(onClick = { askSeries = null; actions.keepSeries(list, null) }) { Text("그냥 받기") } },
        )
    }
}

/** One volume's details over the list, while one is open. */
@Composable
internal fun MetaBookOverlay(
    openBookState: MutableState<MetaBook?>, api: MetaSource, ownedSet: Set<String>, pinnedSet: Set<String>,
    progress: Map<String, Float>, libNames: Map<Int, String>, actions: MetaShelfActions, onTag: (String) -> Unit,
) {
    var openBook by openBookState
    openBook?.let { b ->
        BookDetail(
            b, api, owned = api.downloadUrl(b) in ownedSet, pinned = api.downloadUrl(b) in pinnedSet,
            progress = progress[api.key(b)],
            library = b.libraryId?.let { libNames[it] },
            onBack = { openBook = null },
            onRead = { actions.readNow(b) },
            onKeep = { actions.keep(b) },
            onTag = { openBook = null; onTag(it) },
        )
    }
}
