package com.oasisreader.app.ui

import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.MutableState
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import com.oasisreader.app.ui.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.oasisreader.app.data.OpdsClient
import com.oasisreader.app.data.OpdsEntry
import com.oasisreader.app.data.OpdsFeed
import com.oasisreader.app.data.OpdsSlotPlan
import com.oasisreader.app.meta.PageSlots
import kotlinx.coroutines.launch

internal sealed interface FeedState {
    data object Loading : FeedState
    data class Ready(val feed: OpdsFeed) : FeedState
    data class Failed(val message: String) : FeedState
}

/** Pages fetched at most for a client-side sort or a whole-folder download. */
internal const val MAX_SORT_PAGES = 40

/** Where the catalog is: the stack of pages and the folder name of each. OpdsScreen owns both lists. */
internal class OpdsPath(
    private val serverId: String,
    val stack: SnapshotStateList<String>,
    val labels: SnapshotStateList<String>,   // folder name shown for each stack level
) {
    /** This folder, as the 출처 of a book received here (다음 권 / 있던 폴더 열기). */
    fun here(): String? = com.oasisreader.app.data.BookOrigin.opds(serverId, stack.toList(), labels.toList())
    fun open(url: String, label: String) { stack.add(url); labels.add(label) }
    fun popTo(level: Int) { while (stack.size > level + 1) { stack.removeAt(stack.size - 1); labels.removeAt(labels.size - 1) } }
    fun goTo(p: OpdsFavorites.Place) {
        if (p.urls.isEmpty()) return
        stack.clear(); stack.addAll(p.urls); labels.clear(); labels.addAll(p.labels)
    }
}

/** One step of the catalog path: what came from the server and where the list stood (119). */
internal class OpdsLevel {
    val state = mutableStateOf<FeedState>(FeedState.Loading)
    val extra = mutableStateListOf<OpdsEntry>()   // "more" pages appended
    val nextUrl = mutableStateOf<String?>(null)
    val loadingMore = mutableStateOf(false)
    val moreArrived = mutableIntStateOf(0)        // pages "더 보기" has brought: a sort goes on after each
    val failedMore = mutableStateOf<String?>(null)
    val loadingAll = mutableStateOf<Int?>(null)   // entries loaded so far while fetching every page
    var sortCapped = false                        // page limit hit: stop auto-fetching
    // 123: with a known size and page addresses, every place is on the list and pages come as they are looked at
    val slots = PageSlots<OpdsEntry> { it.id }
    val slotsVersion = mutableIntStateOf(0)
    var plan: OpdsSlotPlan? = null
    // where the rows and the tiles stood
    var rows = LazyListState()
        private set
    var tiles = LazyGridState()
        private set

    /** The list as places (123), when [feed] allows it. False: it is read page after page as before. */
    fun enterSlots(feed: OpdsFeed): Boolean {
        val p = OpdsSlotPlan.of(feed) ?: return false
        plan = p; extra.clear(); nextUrl.value = null; sortCapped = false
        slots.start(p.total, p.pageSize)
        slots.put(1, slots.epoch, feed.entries)
        slotsVersion.intValue++
        return true
    }

    /** Back to page after page (another sort needs the whole list): the next link of the first page goes on. */
    fun leaveSlots(feed: OpdsFeed?) {
        slots.reset(); plan = null; slotsVersion.intValue++
        extra.clear(); nextUrl.value = feed?.next; sortCapped = false
    }

    /** 목록 ↔ 타일 switched: both start at the top again. */
    fun forgetPlace() { rows = LazyListState(); tiles = LazyGridState() }
}

/** The end of the list on screen: the next page comes by itself (a failed page waits for the button). */
internal class OpdsPaging(
    private val context: Context,
    private val client: OpdsClient,
    private val scope: CoroutineScope,
    private val level: OpdsLevel,
) {
    private var nextUrl by level.nextUrl
    var loadingMore by level.loadingMore
        private set
    var failedMore by level.failedMore
        private set

    /** Every page is being fetched (for a sort): the end of the list leaves it to that. */
    val gathering: Boolean get() = level.loadingAll.value != null

    fun loadMore(more: String) {
        if (loadingMore || gathering) return
        loadingMore = true
        scope.launch {
            try {
                val f = client.fetch(more)
                level.extra.addAll(f.entries); nextUrl = f.next; failedMore = null
                level.moreArrived.intValue++
            } catch (e: Exception) {
                failedMore = more
                com.oasisreader.app.ui.Notice.show(context, e.message ?: "불러오기 실패")
            } finally { loadingMore = false }
        }
    }
}

@Composable
internal fun OpdsMoreRow(more: String, paging: OpdsPaging) {
    LaunchedEffect(more, paging.gathering) { if (paging.failedMore != more) paging.loadMore(more) }
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        if (paging.loadingMore || paging.gathering) CircularProgressIndicator(Modifier.size(24.dp))
        else TextButton(onClick = { paging.loadMore(more) }) { Text(if (paging.failedMore == more) "다시 불러오기" else "더 보기") }
    }
}

/** 123: fetches pages of a list laid out as places. */
internal class OpdsSlotLoader(private val client: OpdsClient, private val level: OpdsLevel) {
    /** One page for the places under the eyes. False: it did not come (its places stay empty, asked again at the next stop). */
    suspend fun load(page: Int, epoch: Int): Boolean {
        val plan = level.plan ?: return false
        return try {
            val f = client.fetch(plan.urls.at(page))
            val ok = level.slots.put(page, epoch, f.entries)
            if (ok) level.slotsVersion.intValue++
            ok
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            level.slots.failed(page, epoch); throw e
        } catch (e: Exception) {
            level.slots.failed(page, epoch); false
        }
    }

    /** Every page of the places [first]..[last] that is not here yet, one after the other. Throws when one does not come. */
    suspend fun fill(first: Int, last: Int) {
        val plan = level.plan ?: return
        val slots = level.slots
        val epoch = slots.epoch
        for (p in slots.missing(first, last)) {
            val f = client.fetch(plan.urls.at(p))
            if (!slots.put(p, epoch, f.entries)) return
            level.slotsVersion.intValue++
            level.loadingAll.value = slots.loadedItems().size
        }
    }
}
