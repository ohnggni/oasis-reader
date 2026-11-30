package com.oasisreader.app.reader

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.oasisreader.app.ai.AiClient
import com.oasisreader.app.ai.AiConfig
import com.oasisreader.app.ai.AiPrefs
import com.oasisreader.app.ai.AiPrompt
import com.oasisreader.app.ai.AiReply
import com.oasisreader.app.ai.ChapterTranslator
import com.oasisreader.app.ai.TranslationCache
import com.oasisreader.app.data.BookStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 110 번역해서 읽기, per book: the chapter on screen is translated whole and then shown
 * translated (the page is built again); the next chapter is translated meanwhile so it opens
 * translated. Leaving the reader stops the work ([scope]); what was paid for is kept.
 */
internal class ReaderTranslate(
    private val app: Context, private val store: BookStore, private val bookId: String, private val scope: CoroutineScope,
) {
    var on by mutableStateOf(AiPrefs.of(app).getBoolean(onKey(bookId), false))
        private set
    /** "번역 중 40%" while the chapter on screen is being translated. */
    var status by mutableStateOf<String?>(null)
        private set

    private val cache = TranslationCache(app.filesDir)
    private val running = HashMap<Int, Job>()
    /** Chapters whose leftover paragraphs (told by the page) were already asked for this time. */
    private val askedLeft = HashSet<Int>()
    private var current = -1
    /** Builds the page on screen again (its translation is ready). */
    private var reload: () -> Unit = {}

    /** Whether the first-time note (paid service, chapter by chapter) has been agreed to. */
    fun seen() = AiPrefs.of(app).getBoolean(SEEN, false)

    fun set(value: Boolean) {
        if (value) AiPrefs.of(app).edit().putBoolean(SEEN, true).apply()
        on = value
        AiPrefs.of(app).edit().putBoolean(onKey(bookId), value).apply()
        if (!value) {
            running.values.forEach { it.cancel() }
            running.clear()
            status = null
        }
    }

    /**
     * For the page being built: chapter [spine]'s translations when it is on and every paragraph
     * has one; null shows the original (also while it is being translated).
     */
    suspend fun forPage(paths: List<String>, spine: Int): Map<String, String>? {
        if (!on) return null
        return withContext(Dispatchers.IO) {
            val saved = cache.read(bookId, spine) ?: return@withContext null
            val paras = paragraphs(paths, spine) ?: return@withContext null
            if (cache.complete(saved, paras)) saved.items else null
        }
    }

    /** A chapter has been opened: translate it if need be ([reload] when done), then the next. */
    fun opened(paths: List<String>, spine: Int, reload: () -> Unit) {
        current = spine
        this.reload = reload
        if (!on) return
        if (running[spine]?.isActive != true) status = null
        ensure(paths, spine)
    }

    /** The page found paragraphs it has no translation for ([json]: a list of them). */
    fun leftOver(spine: Int, json: String, reload: () -> Unit) {
        if (!on || spine != current || !askedLeft.add(spine)) return
        val texts = runCatching { Json.decodeFromString(ListSerializer(String.serializer()), json) }.getOrNull()
            ?.map { ChapterTranslator.key(it) }?.filter { ChapterTranslator.needs(it) }?.distinct().orEmpty()
        if (texts.isEmpty()) return
        val config = config() ?: return
        scope.launch {
            try {
                val have = withContext(Dispatchers.IO) { cache.read(bookId, spine)?.items.orEmpty() }
                val got = ChapterTranslator.translate(texts, have, asker(config))
                if (got.isNotEmpty()) {
                    keep(spine, config, got)
                    if (on && spine == current) reload()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // the page stays as it is: those paragraphs in the original
            }
        }
    }

    private fun ensure(paths: List<String>, spine: Int) {
        if (running[spine]?.isActive == true) return
        val config = config() ?: run {
            com.oasisreader.app.ui.Notice.show(app, "AI 연결이 꺼져 있어 번역하지 못했습니다")
            return
        }
        running[spine] = scope.launch {
            try {
                val paras = withContext(Dispatchers.IO) { paragraphs(paths, spine) }
                if (paras != null && paras.isNotEmpty()) {
                    val have = withContext(Dispatchers.IO) { cache.read(bookId, spine)?.items.orEmpty() }
                    val got = ChapterTranslator.translate(
                        paras, have, asker(config),
                        progress = { n, total ->
                            if (spine == current && total > 0) status = "번역 중 ${n * 100 / total}%"
                        },
                    )
                    if (spine == current) status = null
                    if (got.isNotEmpty()) {
                        keep(spine, config, got)
                        if (on && spine == current) reload()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (spine == current) {
                    status = null
                    val why = if (e is ChapterTranslator.Failed) e.message.orEmpty() else AiClient.reason(config.service, e)
                    com.oasisreader.app.ui.Notice.show(app, "번역하지 못했습니다: $why")
                }
                return@launch
            } finally {
                running.remove(spine)
            }
            // the next chapter, while this one is read
            val next = spine + 1
            if (on && spine == current && next < paths.size && running[next]?.isActive != true) ensure(paths, next)
        }
    }

    private fun config(): AiConfig? = AiPrefs.active(app)?.takeIf { it.model.isNotBlank() }

    private fun paragraphs(paths: List<String>, spine: Int): List<String>? = runCatching {
        ChapterTranslator.paragraphs(File(store.contentDir(bookId), paths[spine]).readText())
    }.getOrNull()

    /** One request, its tokens counted for the service that answered. */
    private fun asker(config: AiConfig): suspend (AiPrompt) -> AiReply = { prompt ->
        AiClient.ask(config, prompt).also { AiPrefs.addTokens(app, config.service, it.tokens) }
    }

    /** What has been paid for is written even if the reader is left just then. */
    private suspend fun keep(spine: Int, config: AiConfig, items: Map<String, String>) {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { cache.add(bookId, spine, config.model, items) }
        }
    }

    private companion object {
        const val SEEN = "tr_seen"
        fun onKey(bookId: String) = "tr_on_$bookId"
    }
}

/** 110: shown once, the first time 번역해서 읽기 is turned on. */
@androidx.compose.runtime.Composable
internal fun TranslateFirstDialog(onYes: () -> Unit, onNo: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onNo,
        title = { com.oasisreader.app.ui.Text("🌐 번역해서 읽기") },
        text = {
            com.oasisreader.app.ui.Text(
                "AI 연결의 유료 API로 장 단위로 번역해요. 장편 한 권에 대략 수백 원이고, 사용량은 AI 연결에서 볼 수 있어요.\n\n" +
                    "지금 쪽만 가볍게 보려면 글자를 길게 눌러 [쪽 전체] → [찾아보기]로 파파고 같은 번역 앱을 쓸 수 있어요.",
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onYes) { com.oasisreader.app.ui.Text("켜기") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onNo) { com.oasisreader.app.ui.Text("취소") } },
    )
}
