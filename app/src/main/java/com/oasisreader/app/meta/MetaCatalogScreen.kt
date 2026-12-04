package com.oasisreader.app.meta

import com.oasisreader.app.data.BookStore
import android.content.Context
import com.oasisreader.app.data.MetaLibrary
import com.oasisreader.app.data.MetaPick
import com.oasisreader.app.data.MetaSeries
import com.oasisreader.app.data.MetaBook
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.oasisreader.app.data.Downloads
import com.oasisreader.app.data.Server
import com.oasisreader.app.data.ServerSettings
import com.oasisreader.app.data.db.AppDatabase
import com.oasisreader.app.ui.EmojiButton
import com.oasisreader.app.ui.TopBar
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/**
 * The bookoasis catalog as it should be: libraries → series (newest first by real file date)
 * → volumes with clean titles. Data from oasis-meta, files from bookoasis.
 */
/** 📂 있던 폴더 열기: the series the meta catalog of that server should open with, once. */
object MetaCatalogNav {
    val pending = HashMap<String, MetaSeries>()
}

@Composable
fun MetaCatalogScreen(
    serverId: String,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpdsFolders: () -> Unit,
    onOpenBook: (String) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val server = remember(serverId) { ServerSettings(app).get(serverId) ?: Server("", "OPDS", "", "", "") }
    val api = remember(server) { MetaSources.of(server) }
    val prefs = remember { app.getSharedPreferences("meta_catalog", android.content.Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.get(app) }

    var libraries by remember { mutableStateOf<List<MetaLibrary>?>(null) }
    val libNames: Map<Int, String> = libraries.orEmpty().associate { it.id to it.name }
    var libError by remember { mutableStateOf<String?>(null) }
    // chosen categories (none = 전체); older versions kept a single one under library_<server>
    val libIdsState = remember {
        mutableStateOf(
            prefs.getStringSet("libraries_$serverId", null)?.mapNotNull { it.toIntOrNull() }?.toSet()
                ?: setOfNotNull(prefs.getInt("library_$serverId", -1).takeIf { it >= 0 }),
        )
    }
    var libIds by libIdsState
    // 131: a saved filter or collection (Kavita) instead of libraries; one at most
    val pickState = remember { mutableStateOf(MetaPick.parse(prefs.getString("pick_$serverId", null))) }
    val pick by pickState
    var picks by remember { mutableStateOf<List<MetaPick>>(emptyList()) }
    // 134: a name touched in a series' card opens the series of that name for a moment; back = that series again
    var tempReturn by remember { mutableStateOf<Pair<MetaSeries, MetaPick?>?>(null) }
    LaunchedEffect(pick) { if (tempReturn != null && pick?.kind?.temporary != true) tempReturn = null }
    // 138: 필터 순서 chosen in the sort menu: the saved filter's own sort instead of the chip's
    val filterSortState = remember { mutableStateOf(false) }
    val filterSort by filterSortState
    // 134: where the search looks (Kavita): the title, the summary, genres, tags, writers; the last one is kept
    val searchFieldState = remember { mutableStateOf(prefs.getString("search_field", "title") ?: "title") }
    var searchField by searchFieldState
    val libParam = MetaPick.scope(pick, libIds.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(","))
    // file formats (none = 전체), combined with the categories (both must match)
    val fmtKeysState = remember {
        mutableStateOf(prefs.getStringSet("formats_$serverId", null)?.filter { k -> CatalogFormats.ALL.any { it.key == k } }?.toSet() ?: emptySet())
    }
    var fmtKeys by fmtKeysState
    val fmtParam = CatalogFormats.param(fmtKeys)
    val presetsState = remember { mutableStateOf(CatalogPresets.load(app, serverId)) }
    val savingPresetState = remember { mutableStateOf(false) }
    // older versions kept RECENT / OLDEST (date, newest or oldest first)
    val storedSort = prefs.getString("sort", null)
    val sortState = remember {
        mutableStateOf(
            when (storedSort) { "RECENT", "OLDEST" -> SeriesSort.DATE; else -> runCatching { SeriesSort.valueOf(storedSort ?: "") }.getOrDefault(SeriesSort.DATE) },
        )
    }
    var sort by sortState
    val sortDescState = remember {
        mutableStateOf(if (prefs.contains("sort_desc")) prefs.getBoolean("sort_desc", true) else storedSort != "OLDEST" && sort.defaultDesc)
    }
    var sortDesc by sortDescState
    var query by remember { mutableStateOf("") }
    val activeQueryState = remember { mutableStateOf("") }
    var activeQuery by activeQueryState
    val searchBooksState = remember { mutableStateOf(false) }   // search volumes instead of series
    val searchBooks by searchBooksState
    // series view: tiles (size adjustable) or a list, remembered per phone
    val seriesListState = remember { mutableStateOf(prefs.getBoolean("series_list", false)) }
    val seriesList by seriesListState
    val seriesTileState = remember { mutableIntStateOf(prefs.getInt("series_tile", SERIES_TILE_DEFAULT).let { v -> SERIES_TILE_STEPS.minBy { kotlin.math.abs(it - v) } }) }
    val seriesTile by seriesTileState
    // 119: the list stays where it was while a series is open; 목록 ↔ 타일 starts at the top
    val place = remember(seriesList) { MetaPlace() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var openSeries by remember { mutableStateOf<MetaSeries?>(MetaCatalogNav.pending.remove(serverId)) }   // 📂 있던 폴더 열기 opens a series
    val openBookState = remember { mutableStateOf<MetaBook?>(null) }   // detail sheet over the list
    var openBook by openBookState
    var reload by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }

    val seriesItems = remember { mutableStateListOf<MetaSeries>() }
    val bookItems = remember { mutableStateListOf<MetaBook>() }
    val pageState = remember { mutableIntStateOf(1) }
    val page by pageState
    val hasMoreState = remember { mutableStateOf(false) }
    val hasMore by hasMoreState
    val totalState = remember { mutableStateOf<Int?>(null) }        // all that match (from oasis-meta)
    val total by totalState
    val totalBooksState = remember { mutableStateOf<Int?>(null) }
    val totalBooks by totalBooksState
    val loadingState = remember { mutableStateOf(false) }
    val loading by loadingState
    val errorState = remember { mutableStateOf<String?>(null) }
    val error by errorState
    val noteState = remember { mutableStateOf<String?>(null) }
    val note by noteState

    LaunchedEffect(reload) {
        libError = null
        libraries = try { api.libraries() } catch (e: Exception) { libError = e.message; null }
    }

    // 131: saved filters and collections; a saved choice that is gone from the server falls back to 전체
    LaunchedEffect(reload) {
        val found = try { api.picks() } catch (e: Exception) { return@LaunchedEffect }
        picks = found
        pick?.takeIf { !it.kind.temporary }?.let { p ->
            val now = found.firstOrNull { it.kind == p.kind && it.id == p.id }
            if (now == null) { pickState.value = null; prefs.edit().remove("pick_$serverId").apply() }
            else if (now != p) { pickState.value = now; prefs.edit().putString("pick_$serverId", now.stored()).apply() }
        }
    }

    // 121: with a known size every place is on the list; the pages come as they are looked at
    val slots = remember { PageSlots<MetaSeries>(::seriesKey) }
    val slotsVersionState = remember { mutableIntStateOf(0) }
    val slotsVersion by slotsVersionState
    // 132: when the first page came, and a newer one that waits for the reader to come back to the top
    val freshness = remember { ListFreshness<com.oasisreader.app.data.MetaPage<MetaSeries>>() }

    val loader = MetaPageLoader(
        api, libParam, fmtParam, seriesItems, bookItems,
        libIdsState, fmtKeysState, sortState, sortDescState, activeQueryState, searchBooksState,
        pageState, hasMoreState, totalState, totalBooksState, loadingState, errorState,
        slots, slotsVersionState, filterSortState, searchFieldState, noteState, freshness,
    )

    LaunchedEffect(libParam, fmtParam, sort, sortDesc, filterSort, activeQuery, searchBooks, reload, if (activeQuery.isNotBlank()) searchField else "") {
        // a new list starts at the top. Only asked for, never waited on: the one that is not on the
        // screen has not been laid out, and a suspending scroll would wait for that for good
        place.rows.requestScrollToItem(0); place.tiles.requestScrollToItem(0)
        loader.loadPage(1)
    }

    // 132: the first page is asked for again (quietly) when the list is looked at again after a minute:
    // back from a series, back to the app. Further down the list only the count changes, until the top.
    val loaderLive by androidx.compose.runtime.rememberUpdatedState(loader)
    fun atTop() = if (seriesList) place.rows.firstVisibleItemIndex == 0 else place.tiles.firstVisibleItemIndex == 0
    fun jumpToTop() { place.rows.requestScrollToItem(0); place.tiles.requestScrollToItem(0) }
    val recheck by androidx.compose.runtime.rememberUpdatedState<() -> Unit> {
        if (openSeries == null && freshness.due(System.currentTimeMillis())) scope.launch {
            val top = atTop()
            val before = slots.epoch
            if (loaderLive.refreshFirst(top) && top && slots.epoch != before) jumpToTop()
        }
    }
    LaunchedEffect(openSeries) { if (openSeries == null) recheck() }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) recheck() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(place, seriesList) {
        androidx.compose.runtime.snapshotFlow { atTop() }.collect { top ->
            if (top && freshness.pending != null && loaderLive.applyPending()) jumpToTop()
        }
    }

    // 121: when the list has been still for a moment, fetch the pages under the eyes that are not here yet
    val loaderNow by androidx.compose.runtime.rememberUpdatedState(loader)
    LaunchedEffect(place, seriesList) {
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        androidx.compose.runtime.snapshotFlow {
            val v = slotsVersionState.intValue
            val shown = if (seriesList) place.rows.layoutInfo.visibleItemsInfo.map { it.index } else place.tiles.layoutInfo.visibleItemsInfo.map { it.index }
            Triple(shown.minOrNull() ?: 0, shown.maxOrNull() ?: 0, v)
        }.debounce(300).collect { (first, last, _) ->
            if (!slots.active || loaderNow.isLoading) return@collect
            val e = slots.epoch
            for (p in slots.pick(first, last)) scope.launch { loaderNow.loadSlot(p, e) }
        }
    }

    val owned by remember { db.books().observeSourceUrls() }.collectAsState(initial = emptyList())
    val ownedSet = remember(owned) { owned.toSet() }
    val pinnedList by remember { db.books().observePinnedSourceUrls() }.collectAsState(initial = emptyList())
    val pinnedSet = remember(pinnedList) { pinnedList.toSet() }
    val progress by Downloads.progress.collectAsState()
    val store = remember { com.oasisreader.app.data.BookStore.get(app) }

    val actions = MetaShelfActions(context, app, server, api, scope, db, store, ownedSet, pinnedSet, onOpenBook)
    // (series name, books, what part: null = the whole series, else "처음부터 「…」까지")
    val askSeriesState = remember { mutableStateOf<Triple<String, List<MetaBook>, String?>?>(null) }
    var askSeries by askSeriesState
    MetaAskSeriesDialog(askSeriesState, actions)

    // 113: a keyword in a volume's details — the catalog, searched for volumes with that word
    fun searchTag(tag: String) {
        openSeries = null
        query = tag
        activeQuery = tag
        searchBooksState.value = true
        keyboard?.hide(); focus.clearFocus()
    }

    // ── series detail ─────────────────────────────────────────────
    openSeries?.let { s -> Box(Modifier.fillMaxSize()) {
        SeriesDetail(
            series = s, library = libNames[s.libraryId], prefs = prefs, listState = seriesListState, tileState = seriesTileState,
            format = fmtParam, api = api, ownedSet = ownedSet, pinnedSet = pinnedSet, progress = progress,
            onBack = { openSeries = null },
            onBook = { openBook = it },
            onAction = actions::openOrDownload,
            onDownloadAll = { list -> askSeries = Triple(s.seriesName, list, null) },
            onDownloadRange = { list, range -> askSeries = Triple(s.seriesName, list, range) },
            onFind = { p ->
                // from another such list: the choice from before the first one stays
                val before: MetaPick? = if (pick?.kind?.temporary == true) tempReturn?.second else pick
                tempReturn = s to before
                query = ""; activeQuery = ""; searchBooksState.value = false
                filterSortState.value = false
                pickState.value = p
                openSeries = null
            },
        )
        MetaBookOverlay(openBookState, api, ownedSet, pinnedSet, progress, libNames, actions, ::searchTag)
    }
        return
    }

    // back from such a list: the series it was opened from, and the choice there was before
    val leaveList: () -> Unit = {
        tempReturn?.let { (s, before) -> tempReturn = null; pickState.value = before; openSeries = s } ?: onBack()
    }
    Box(Modifier.fillMaxSize()) {
    BackHandler(onBack = leaveList)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(server.name, onBack = leaveList) {
            com.oasisreader.app.ui.HomeButton()
            if (!api.viewTabs) EmojiButton("📂", "OPDS 폴더로 보기", onOpdsFolders)
            EmojiButton("⚙️", "서버 설정", onOpenSettings)
        }
        if (api.viewTabs) com.oasisreader.app.ui.CatalogViewSwitch(organized = true, onOrganized = {}, onFolders = onOpdsFolders)
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
        if (api.searchFields) MetaSearchFieldChip(searchField) { searchField = it; prefs.edit().putString("search_field", it).apply() }
        com.oasisreader.app.ui.CompactSearchField(
            value = query,
            onValueChange = { query = it; if (it.isBlank()) activeQuery = "" },
            placeholder = if (api.searchesBooks) "시리즈·제목·저자 검색" else if (api.searchFields) searchPlaceholder(searchField) else "시리즈 검색",
            onSearch = {
                activeQuery = query.trim()
                // results take the screen: put the keyboard away
                keyboard?.hide(); focus.clearFocus()
            },
            modifier = Modifier.weight(1f),
        )
        }
        MetaFilterRow(app, serverId, prefs, libraries, picks, pickState, filterSortState, libIdsState, fmtKeysState, presetsState, savingPresetState, sortState, sortDescState, activeQuery, searchBooks, api.filtersFormats)
        MetaCountRow(
            prefs, loading, seriesItems.isEmpty() && !slots.active, bookItems.isEmpty(), seriesItems.size, bookItems.size, hasMore, total, totalBooks,
            activeQuery, searchBooksState, seriesListState, seriesTileState, api.searchesBooks,
        )

        PullRefresh(
            refreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    try {
                        if (activeQuery.isNotBlank() && searchBooks) loader.loadPage(1)
                        else if (loader.refreshFirst(atTop = true)) jumpToTop()
                        else android.widget.Toast.makeText(context, "새로 받지 못했습니다", android.widget.Toast.LENGTH_SHORT).show()
                    } finally { refreshing = false }
                }
            },
        ) { MetaResults(
            api, error ?: libError, libIds, pick, note, libNames, activeQuery, searchBooks, seriesItems, bookItems,
            seriesList, seriesTile, loading, hasMore, page, ownedSet, progress,
            onRetry = { reload++ }, onOpdsFolders = onOpdsFolders, onOpenSettings = onOpenSettings,
            onSeries = { openSeries = it }, onBook = { openBook = it }, onAction = actions::openOrDownload,
            onMore = { scope.launch { loader.loadPage(page + 1) } }, place = place,
            slots = slots, slotsVersion = slotsVersion,
        ) }
    }
    MetaBookOverlay(openBookState, api, ownedSet, pinnedSet, progress, libNames, actions, ::searchTag)
    }
}
