package com.oasisreader.app.audio

import androidx.compose.runtime.MutableState
import android.content.SharedPreferences
import com.oasisreader.app.ui.OgMenu
import com.oasisreader.app.ui.EmojiText
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import com.oasisreader.app.ui.FastScroller
import com.oasisreader.app.ui.grouped
import com.oasisreader.app.ui.scrollTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.MutableIntState
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.oasisreader.app.ui.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The 칩 row of the 서가: presets, 검색 대상, 카테고리, 읽음, 정렬. AudiobookScreen owns the states. */
@Composable
internal fun AudioShelfFilters(
    serverId: String, prefs: SharedPreferences, libraries: List<AudioLibrary>,
    libIdsState: MutableState<Set<Int>>, presetsState: MutableState<List<com.oasisreader.app.meta.CatalogPreset>>,
    savingPresetState: MutableState<Boolean>, fieldState: MutableState<String>, readFilterState: MutableState<String>,
    sortState: MutableState<AudioSort>, sortDescState: MutableState<Boolean>,
) {
    val context = LocalContext.current
    var libIds by libIdsState
    var presets by presetsState
    var savingPreset by savingPresetState
    var field by fieldState
    var readFilter by readFilterState
    var sort by sortState
    var sortDesc by sortDescState
    fun setLibs(v: Set<Int>) { libIds = v; prefs.edit().putStringSet("libs_$serverId", v.map { it.toString() }.toSet()).apply() }
    com.oasisreader.app.meta.PresetChip(
        presets = presets, libs = libIds, formats = emptySet(),
        onPick = { p -> setLibs(p?.libraries?.toSet() ?: emptySet()) },
        onSaveCurrent = { savingPreset = true },
    )
    if (savingPreset) com.oasisreader.app.meta.PresetDialog(
        initial = com.oasisreader.app.meta.CatalogPreset("", libIds.sorted()),
        libraries = null,
        onSave = { p -> presets = presets + p; com.oasisreader.app.meta.CatalogPresets.save(context, serverId, presets); savingPreset = false },
        onDelete = null,
        onDismiss = { savingPreset = false },
    )
    SearchFieldChip(field) { field = it; prefs.edit().putString("search_field", it).apply() }
    CategoryChip(libraries, libIds) { setLibs(it) }
    ReadStateChip(readFilter) { readFilter = it; prefs.edit().putString("read_$serverId", it).apply() }
    com.oasisreader.app.ui.SortChip(
        options = AudioSort.entries, selected = sort, desc = sortDesc,
        label = { it.label }, kind = { it.kind }, defaultDesc = { it.defaultDesc },
        short = { when (it) { AudioSort.FOLDER -> "폴더"; AudioSort.ADDED -> "추가일"; else -> it.label } },
        onChange = { o, d -> sort = o; sortDesc = d; prefs.edit().putString("sort", o.name).putBoolean("sort_desc", d).apply() },
    )
}

@Composable
internal fun AudioShelf(
    filters: @Composable () -> Unit,
    query: String, onQuery: (String) -> Unit, onSearch: () -> Unit,
    items: List<AudioItem>, hasMore: Boolean, loading: Boolean, page: Int, error: String?, web: BookOasisWeb,
    count: String?,
    prefs: SharedPreferences, listState: MutableState<Boolean>, tileState: MutableIntState, place: com.oasisreader.app.meta.MetaPlace,
    slots: com.oasisreader.app.meta.PageSlots<AudioItem>, slotsVersion: Int,
    load: (Int) -> Unit, onOpen: (AudioItem) -> Unit,
) {
    val asList by listState
    val tile by tileState
    // with a known size every place is on the list; the ones not come yet are empty
    val slotted = slots.takeIf { it.active && slotsVersion >= 0 }
    val shown = slotted?.size ?: items.size
    val itemAt: (Int) -> AudioItem? = { i -> if (slotted != null) slotted.get(i) else items.getOrNull(i) }
    val keyAt: (Int) -> String = { i -> itemAt(i)?.let { "${it.id}:${it.title}:$i" } ?: "~$i" }
    Column {
        com.oasisreader.app.ui.CompactSearchField(
            value = query, onValueChange = onQuery, placeholder = "검색 (🔍 칩에서 제목·작가·주제)", onSearch = onSearch,
            onClear = onSearch,
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(com.oasisreader.app.ui.MiniChipGap),
            verticalAlignment = Alignment.CenterVertically,
        ) { filters() }
        AudioCountRow(count, prefs, listState, tileState)
        when {
            error != null && shown == 0 -> Column(Modifier.padding(24.dp)) {
                EmojiText("⚠️ $error", color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { load(1) }) { Text("다시 시도") }
            }
            loading && shown == 0 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            shown == 0 -> Text("오디오북이 없습니다.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
            asList -> Box(Modifier.fillMaxSize()) {
              LazyColumn(Modifier.fillMaxSize(), state = place.rows, contentPadding = PaddingValues(bottom = 90.dp)) {
                items(shown, key = keyAt) { i ->
                    val it = itemAt(i)
                    if (it == null) { AudioRowGap(); return@items }
                    if (slotted == null && i == items.lastIndex && hasMore && !loading) LaunchedEffect(page) { load(page + 1) }
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(it) }.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        com.oasisreader.app.ui.AudioCover(it.cover?.let(web::absolute), it.title, { u -> web.bytes(u) }, Modifier.width(52.dp).aspectRatio(0.75f))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(it.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            it.author?.let { a -> Text(a, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            audioRowLine(it)?.let { l -> Text(l, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        if (it.completed) EmojiText("✅", modifier = Modifier.padding(start = 8.dp))
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                }
              }
              FastScroller(remember(place.rows) { place.rows.scrollTarget() }, { audioBubble(itemAt(it), it) })
            }
            else -> Box(Modifier.fillMaxSize()) {
              LazyVerticalGrid(
                state = place.tiles,
                columns = GridCells.Adaptive(tile.dp),
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                contentPadding = PaddingValues(bottom = 90.dp),
              ) {
                items(shown, key = keyAt) { i ->
                    val it = itemAt(i)
                    if (it == null) { AudioTileGap(); return@items }
                    if (slotted == null && i == items.lastIndex && hasMore && !loading) LaunchedEffect(page) { load(page + 1) }
                    Column(Modifier.padding(6.dp).clickable { onOpen(it) }) {
                        com.oasisreader.app.ui.AudioCover(it.cover?.let(web::absolute), it.title, { u -> web.bytes(u) }, Modifier.fillMaxWidth().aspectRatio(0.75f))
                        it.progress?.takeIf { p -> p > 0 }?.let { p ->
                            LinearProgressIndicator(progress = { (p / 100).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 3.dp).height(2.dp))
                        }
                        Text((if (it.completed) "✅ " else "") + it.title, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                        it.author?.let { a -> Text(a, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        audioDate(it.added)?.let { d -> Text(d, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                    }
                }
              }
              FastScroller(remember(place.tiles) { place.tiles.scrollTarget() }, { audioBubble(itemAt(it), it) })
            }
        }
    }
}

/** The fast-scroll bubble: the title's initial; for a place not come yet, how far down it is. */
private fun audioBubble(a: AudioItem?, i: Int): String? =
    if (a != null) com.oasisreader.app.data.ShelfSearch.initial(a.title) else "약 ${(i + 1).grouped()}번째"

private val GapColor @Composable get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)

/** An empty place in the list: its page has not come. */
@Composable
private fun AudioRowGap() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(52.dp).aspectRatio(0.75f).background(GapColor))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth(0.6f).height(14.dp).background(GapColor))
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(0.35f).height(10.dp).background(GapColor))
        }
    }
    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun AudioTileGap() {
    Column(Modifier.padding(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.75f).background(GapColor))
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth(0.7f).height(12.dp).background(GapColor))
    }
}

/** One line: how many (left) · 🔲 타일 ↔ 📃 목록 and 📐 크기 (right), kept apart from the book catalog's choice. */
@Composable
private fun AudioCountRow(count: String?, prefs: SharedPreferences, listState: MutableState<Boolean>, tileState: MutableIntState) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(com.oasisreader.app.ui.MiniChipGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            Text(
                count.orEmpty(), fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp),
            )
        }
        com.oasisreader.app.meta.SeriesViewChips(prefs, listState, tileState, listKey = "audio_list", tileKey = "audio_tile")
    }
}

/** Under a title in the list: "추가일 · 진행 N%", each only when there is a value. */
internal fun audioRowLine(it: AudioItem): String? =
    listOfNotNull(
        audioDate(it.added),
        it.progress?.takeIf { p -> p > 0 }?.let { p -> "진행 ${p.toInt().coerceIn(0, 100)}%" },
    ).joinToString(" · ").ifEmpty { null }

/** Categories with check boxes (none = 전체), like the book catalog. */
@Composable
internal fun CategoryChip(libraries: List<AudioLibrary>, selected: Set<Int>, onChange: (Set<Int>) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        com.oasisreader.app.ui.MiniChip(
            "🗂️ " + when (selected.size) {
                0 -> "전체"
                1 -> libraries.firstOrNull { it.id.toIntOrNull() in selected }?.name ?: "1개"
                else -> "${selected.size}개"
            },
            selected = selected.isNotEmpty(), onClick = { open = true },
            description = "카테고리",
        )
        OgMenu(open, { open = false }) {
            DropdownMenuItem(
                text = { Text("전체") },
                leadingIcon = { androidx.compose.material3.Checkbox(checked = selected.isEmpty(), onCheckedChange = null) },
                onClick = { onChange(emptySet()) },
            )
            HorizontalDivider()
            libraries.forEach { l ->
                val id = l.id.toIntOrNull() ?: return@forEach
                DropdownMenuItem(
                    text = { Text(l.name) },
                    leadingIcon = { androidx.compose.material3.Checkbox(checked = id in selected, onCheckedChange = null) },
                    onClick = { onChange(if (id in selected) selected - id else selected + id) },
                )
            }
            DropdownMenuItem(text = { Text("완료", color = MaterialTheme.colorScheme.primary) }, onClick = { open = false })
        }
    }
}

/** 전체 / 듣는 중·안 들음 / 다 들음 (bookoasis marks a book done when all of it was heard). */
@Composable
internal fun ReadStateChip(value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val options = listOf("" to "전체", "listening" to "다 듣지 않음", "done" to "다 들음")
    Box {
        com.oasisreader.app.ui.MiniChip(
            "🔖 " + (options.firstOrNull { it.first == value }?.second ?: "전체"),
            selected = value.isNotEmpty(), onClick = { open = true },
        )
        OgMenu(open, { open = false }) {
            options.forEach { (v, label) ->
                DropdownMenuItem(text = { Text(label) }, leadingIcon = { com.oasisreader.app.ui.CheckMark(v == value) }, onClick = { open = false; onChange(v) })
            }
        }
    }
}

private val SEARCH_FIELDS = listOf("title" to "제목", "author" to "작가", "topic" to "주제")

/** 🔍 제목 / 작가 / 주제: where the search looks. */
@Composable
internal fun SearchFieldChip(field: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        com.oasisreader.app.ui.MiniChip(
            "🔍 " + (SEARCH_FIELDS.firstOrNull { it.first == field }?.second ?: "제목"),
            onClick = { open = true }, selected = field != "title", description = "검색 대상",
        )
        com.oasisreader.app.ui.OgMenu(expanded = open, onDismissRequest = { open = false }) {
            SEARCH_FIELDS.forEach { (k, label) ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(label + "에서 찾기") },
                    leadingIcon = { com.oasisreader.app.ui.CheckMark(k == field) },
                    onClick = { open = false; onPick(k) },
                )
            }
        }
    }
}
