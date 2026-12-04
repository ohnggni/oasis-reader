package com.oasisreader.app.meta

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oasisreader.app.data.MetaName
import com.oasisreader.app.data.MetaPick
import com.oasisreader.app.data.MetaSeriesInfo
import com.oasisreader.app.ui.OgChip
import com.oasisreader.app.ui.Text

/**
 * 134: what the server says about a series, above its volumes: the summary (three lines, a touch opens
 * it), writers · publishers · year · status, genre and tag chips. Writers, publishers, genres and tags
 * can be touched: [onFind] shows every series that shares one. Only what is there is shown.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun SeriesInfoCard(info: MetaSeriesInfo, onFind: (MetaPick) -> Unit) {
    val summary = info.summary
    val facts = info.year != null || info.status != null
    if (summary == null && info.writers.isEmpty() && info.publishers.isEmpty() && !facts && info.genres.isEmpty() && info.tags.isEmpty()) return
    var open by remember(info) { mutableStateOf(false) }
    var allChips by remember(info) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (summary != null) Text(
            summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().clickable { open = !open },
        )
        if (info.writers.isNotEmpty() || info.publishers.isNotEmpty() || facts) {
            // 작가 · 출판사 · 연도 · 상태: the names can be touched
            val dot = @Composable { Text(" · ", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            val parts = buildList<@Composable () -> Unit> {
                info.writers.forEach { n -> add { Name(n, "✍️ ") { onFind(MetaPick(MetaPick.Kind.WRITER, n.id, n.name)) } } }
                info.publishers.forEach { n -> add { Name(n, "🏢 ") { onFind(MetaPick(MetaPick.Kind.PUBLISHER, n.id, n.name)) } } }
                info.year?.let { y -> add { Fact("${y}년") } }
                info.status?.let { st -> add { Fact(st) } }
            }
            FlowRow(verticalArrangement = Arrangement.Center) {
                parts.forEachIndexed { i, p -> if (i > 0) dot(); p() }
            }
        }
        val chips = info.genres.map { MetaPick.Kind.GENRE to it } + info.tags.map { MetaPick.Kind.TAG to it }
        // collapsed: the first few (about two lines), then "+N"; (FlowRow's own overflow count cannot be
        // read while composing: it crashed)
        val shown = if (allChips) chips else chips.take(COLLAPSED_CHIPS)
        if (chips.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            shown.forEach { (kind, n) ->
                OgChip(false, { onFind(MetaPick(kind, n.id, n.name)) }, { Text(n.name, fontSize = 12.sp) })
            }
            if (chips.size > COLLAPSED_CHIPS) {
                if (allChips) OgChip(false, { allChips = false }, { Text("접기") })
                else OgChip(false, { allChips = true }, { Text("+${chips.size - COLLAPSED_CHIPS}") })
            }
        }
    }
}

private const val COLLAPSED_CHIPS = 6

@Composable
private fun Name(n: MetaName, icon: String, onClick: () -> Unit) {
    Text(
        icon + n.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 4.dp),
    )
}

@Composable
private fun Fact(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
