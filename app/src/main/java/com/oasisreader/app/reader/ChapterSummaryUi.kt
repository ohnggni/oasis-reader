package com.oasisreader.app.reader

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oasisreader.app.ai.AiClient
import com.oasisreader.app.ai.AiPrefs
import com.oasisreader.app.ai.ChapterSummarizer
import com.oasisreader.app.ai.ChapterText
import com.oasisreader.app.ai.SummaryCache
import com.oasisreader.app.data.BookStore
import com.oasisreader.app.ui.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** ✨ AI › 이 장 요약: what the card shows, and the work behind it. Leaving the reader stops it ([scope]). */
internal class ChapterSummary(
    private val app: Context, private val store: BookStore, private val bookId: String, private val scope: CoroutineScope,
) {
    /** The card. [text] is the summary on hand (kept on screen if asking again fails). */
    data class Card(
        val spine: Int, val path: String, val title: String,
        val busy: Boolean = false, val text: String? = null, val error: String? = null, val step: String? = null,
    )

    var card by mutableStateOf<Card?>(null)
        private set
    private var job: Job? = null
    private val cache = SummaryCache(app.filesDir)

    /** Shows the kept summary of this chapter; asks for one only when there is none. */
    fun open(spine: Int, path: String, title: String) {
        job?.cancel()
        job = scope.launch {
            val saved = withContext(Dispatchers.IO) { cache.read(bookId, spine) }
            if (saved != null) card = Card(spine, path, title, text = saved.text)
            else {
                val asked = Card(spine, path, title, busy = true)
                card = asked
                make(asked)
            }
        }
    }

    /** [다시]: a new summary of the same chapter. */
    fun again() {
        val now = card ?: return
        job?.cancel()
        val asked = now.copy(busy = true, error = null, step = null)
        card = asked
        job = scope.launch { make(asked) }
    }

    /** [취소]: back to the summary there was, or the card goes. */
    fun cancel() {
        job?.cancel()
        val now = card ?: return
        card = if (now.text != null) now.copy(busy = false, step = null) else null
    }

    fun close() {
        job?.cancel()
        card = null
    }

    private suspend fun make(asked: Card) {
        fun fail(reason: String) { card = asked.copy(busy = false, step = null, error = reason) }
        val config = AiPrefs.active(app) ?: return fail("AI 연결이 꺼져 있습니다")
        if (config.model.isBlank()) return fail("AI 연결에 모델이 없습니다")
        val text = try {
            // the chapter file as search reads it
            withContext(Dispatchers.IO) { ChapterText.of(File(store.contentDir(bookId), asked.path).readText()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail("장을 읽지 못했습니다")
        }
        if (text.isBlank()) return fail("요약할 글이 없습니다")
        try {
            val summary = ChapterSummarizer.summarize(
                text,
                ask = { prompt -> AiClient.ask(config, prompt).also { AiPrefs.addTokens(app, config.service, it.tokens) } },
                progress = { n, total -> card = asked.copy(step = "$n/$total") },
            )
            withContext(Dispatchers.IO) {
                // not keeping it is no reason to hide it
                runCatching { cache.write(bookId, asked.spine, SummaryCache.Saved(config.model, summary)) }
            }
            card = asked.copy(busy = false, step = null, text = summary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ChapterSummarizer.Failed) {
            fail(e.message.orEmpty())
        } catch (e: Exception) {
            fail(AiClient.reason(config.service, e))
        }
    }
}

/**
 * The summary in a card at the bottom, like Aa's (90): the page above is not dimmed. A tap on the
 * page or back closes it — except while it is being made, so a stray tap does not throw away a
 * request (✕ and 취소 do that).
 */
@Composable
internal fun BoxScope.ChapterSummaryCard(summary: ChapterSummary, barColor: Color, chrome: Color) {
    val card = summary.card ?: return
    val context = LocalContext.current
    BackHandler { summary.close() }
    Box(Modifier.fillMaxSize().swallowTouch { if (summary.card?.busy != true) summary.close() })
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = barColor.copy(alpha = if (com.oasisreader.app.ui.theme.ThemeMode.eink) 1f else 0.96f), contentColor = chrome,
        border = com.oasisreader.app.ui.theme.einkBorder(), shadowElevation = 6.dp,
        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(10.dp).fillMaxWidth(),
    ) {
        Column(
            Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.5f).dp)
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    card.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { summary.close() }, modifier = Modifier.semantics { contentDescription = "닫기" }) {
                    Text("✕", color = chrome)
                }
            }
            if (card.busy) {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "요약 중…" + (card.step?.let { " $it" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { summary.cancel() }) { Text("취소") }
                }
            } else {
                card.error?.let {
                    Text(
                        "⚠️ $it", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(end = 10.dp, bottom = 6.dp),
                    )
                }
                card.text?.let {
                    Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(end = 10.dp)) {
                        // the text to read: full strength, not the bars' muted colour
                        Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(end = 6.dp), horizontalArrangement = Arrangement.End) {
                    card.text?.let { t -> TextButton(onClick = { copyToClipboard(context, t) }) { Text("복사") } }
                    TextButton(onClick = { summary.again() }) { Text("다시") }
                }
            }
        }
    }
}
