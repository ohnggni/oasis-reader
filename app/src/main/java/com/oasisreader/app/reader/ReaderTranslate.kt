package com.oasisreader.app.reader

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.oasisreader.app.ai.AiClient
import com.oasisreader.app.ai.AiConfig
import com.oasisreader.app.ai.AiPrefs
import com.oasisreader.app.ai.AiPrompt
import com.oasisreader.app.ai.AiReply
import com.oasisreader.app.ai.ChapterTranslator
import com.oasisreader.app.ai.TranslateLang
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

/** 116: how a book is shown — the original, the translation, or 대역 (the translation under each paragraph). */
internal enum class TrView(val label: String) {
    ORIGINAL("원문"), TRANSLATED("번역"), PAIR("대역");

    companion object {
        /** [pair] counts only while translating is [on]; it is kept while off, for the ☰ switch. */
        fun of(on: Boolean, pair: Boolean) = if (!on) ORIGINAL else if (pair) PAIR else TRANSLATED
    }
}

/**
 * 110 번역해서 읽기, per book: the chapter on screen is translated whole and then shown
 * translated (the page is built again); the next chapter is translated meanwhile so it opens
 * translated. Leaving the reader stops the work ([scope]); what was paid for is kept.
 */
internal class ReaderTranslate(
    private val app: Context, private val store: BookStore, private val bookId: String, private val scope: CoroutineScope,
    /** The book's own language (OPF dc:language), to leave a book already in the chosen language alone. */
    private val bookLang: () -> String?,
) {
    var on by mutableStateOf(AiPrefs.of(app).getBoolean(onKey(bookId), false))
        private set
    /** 116: translating shows 대역. */
    var pair by mutableStateOf(AiPrefs.of(app).getBoolean(pairKey(bookId), false))
        private set
    val view: TrView get() = TrView.of(on, pair)
    /** This book has been read translated before: the 🌏 button is in the top bar. */
    var used by mutableStateOf(AiPrefs.of(app).getBoolean(usedKey(bookId), false))
        private set
    /** 다음 장 미리 번역 (all books, off at first): only ever the one chapter after the one on screen. */
    var ahead by mutableStateOf(AiPrefs.of(app).getBoolean(AHEAD, false))
        private set
    /** The language this book is translated into (per book; a new book starts with the last one chosen). */
    var lang by mutableStateOf(
        TranslateLang.of(AiPrefs.of(app).getString(langKey(bookId), null))
            ?: TranslateLang.of(AiPrefs.of(app).getString(LAST_LANG, null)) ?: TranslateLang.DEFAULT,
    )
        private set
    /** "번역 중 40%" while the chapter on screen is being translated. */
    var status by mutableStateOf<String?>(null)
        private set

    private val cache = TranslationCache(app.filesDir)
    private val running = HashMap<Int, Job>()
    /** Chapters whose leftover paragraphs (told by the page) were already asked for this time. */
    private val askedLeft = HashSet<Int>()
    /** Told once per language that the book is in it already. */
    private val warnedSame = HashSet<TranslateLang>()
    private var current = -1
    /** Chapters known to be translated whole (so going there asks nothing). */
    private val ready = HashSet<Int>()
    /** Builds the page on screen again (its translation is ready). */
    private var reload: () -> Unit = {}

    /** Whether the first-time note (paid service, chapter by chapter) has been agreed to. */
    fun seen() = AiPrefs.of(app).getBoolean(SEEN, false)

    /** Off keeps what was translated: turned on again, those chapters are not asked for again. */
    fun set(value: Boolean) {
        if (value) {
            AiPrefs.of(app).edit().putBoolean(SEEN, true).putBoolean(usedKey(bookId), true).apply()
            used = true
        }
        on = value
        AiPrefs.of(app).edit().putBoolean(onKey(bookId), value).apply()
        if (!value) {
            running.values.forEach { it.cancel() }
            running.clear()
            status = null
        }
    }

    fun changePair(value: Boolean) {
        pair = value
        AiPrefs.of(app).edit().putBoolean(pairKey(bookId), value).apply()
    }

    /** 원문 · 번역 · 대역 picked. */
    fun show(value: TrView) {
        if (value != TrView.ORIGINAL) changePair(value == TrView.PAIR)
        set(value != TrView.ORIGINAL)
    }

    /** Another language for this book: its own translations (kept apart), made as the chapters are opened. */
    fun changeLang(value: TranslateLang) {
        if (value == lang) return
        lang = value
        AiPrefs.of(app).edit().putString(langKey(bookId), value.code).putString(LAST_LANG, value.code).apply()
        running.values.forEach { it.cancel() }
        running.clear()
        ready.clear()
        askedLeft.clear()
        status = null
    }

    fun changeAhead(value: Boolean) {
        ahead = value
        AiPrefs.of(app).edit().putBoolean(AHEAD, value).apply()
    }

    /**
     * Going from chapter [from] to [to] (translated, not reading aloud): ask first, unless [to] is
     * known to be translated, or is the next one and 미리 번역 is on. Quick (what is known now).
     */
    fun askBefore(from: Int, to: Int): Boolean = on && to != from && !(ahead && to == from + 1) && to !in ready

    /** The same, looking at the kept translation when it is not known yet. */
    suspend fun needsAsk(paths: List<String>, from: Int, to: Int): Boolean =
        askBefore(from, to) && forPage(paths, to) == null

    /** 이 장 다시 번역 (with the model chosen now): the page shows the old one until the new one is done. */
    fun again(paths: List<String>, spine: Int) {
        if (!on) return
        running.remove(spine)?.cancel()
        ready.remove(spine)
        askedLeft.remove(spine)
        cache.remove(bookId, spine, lang.code)
        ensure(paths, spine)
    }

    /**
     * For the page being built: chapter [spine]'s translations when it is on and every paragraph
     * has one; null shows the original (also while it is being translated).
     */
    suspend fun forPage(paths: List<String>, spine: Int): Map<String, String>? {
        if (!on) return null
        return withContext(Dispatchers.IO) {
            val paras = paragraphs(paths, spine, lang) ?: return@withContext null
            // nothing to send (already in this language): nothing to ask about either
            if (paras.isEmpty() || lang.sameAsBook(bookLang(), paras.joinToString(" "))) {
                ready.add(spine)
                return@withContext null
            }
            val saved = cache.read(bookId, spine, lang.code) ?: return@withContext null
            if (cache.complete(saved, paras)) saved.items else null
        }?.also { ready.add(spine) }
    }

    /** A chapter has been opened: translate it if need be ([reload] when done), then the next. */
    fun opened(paths: List<String>, spine: Int, reload: () -> Unit) {
        current = spine
        this.reload = reload
        if (!on) return
        if (running[spine]?.isActive != true) status = null
        ensure(paths, spine)
        // what is next to it, so turning there knows whether to ask
        scope.launch {
            for (n in listOf(spine - 1, spine + 1)) if (n in paths.indices && n !in ready) forPage(paths, n)
        }
    }

    /** The page found paragraphs it has no translation for ([json]: a list of them). */
    fun leftOver(spine: Int, json: String, reload: () -> Unit) {
        if (!on || spine != current || !askedLeft.add(spine)) return
        val texts = runCatching { Json.decodeFromString(ListSerializer(String.serializer()), json) }.getOrNull()
            ?.map { ChapterTranslator.key(it) }?.filter { ChapterTranslator.needs(it, lang) }?.distinct().orEmpty()
        if (texts.isEmpty()) return
        val config = config() ?: return
        val lang = lang
        scope.launch {
            try {
                val have = withContext(Dispatchers.IO) { cache.read(bookId, spine, lang.code)?.items.orEmpty() }
                val got = ChapterTranslator.translate(texts, have, asker(config), lang = lang)
                if (got.isNotEmpty()) {
                    keep(spine, config, got, lang)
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
        val lang = lang
        running[spine] = scope.launch {
            try {
                val paras = withContext(Dispatchers.IO) { paragraphs(paths, spine, lang) }
                val same = paras != null && paras.isNotEmpty() && lang.sameAsBook(bookLang(), paras.joinToString(" "))
                if (same || paras?.isEmpty() == true) {
                    ready.add(spine)
                    if (same && spine == current && warnedSame.add(lang)) {
                        com.oasisreader.app.ui.Notice.show(app, "이 책은 이미 ${lang.label} 책이에요. 번역 언어를 바꿔 주세요")
                    }
                } else if (paras != null) {
                    val have = withContext(Dispatchers.IO) { cache.read(bookId, spine, lang.code)?.items.orEmpty() }
                    val got = ChapterTranslator.translate(
                        paras, have, asker(config),
                        progress = { n, total ->
                            if (spine == current && total > 0) status = "번역 중 ${n * 100 / total}%"
                        },
                        lang = lang,
                    )
                    if (spine == current) status = null
                    ready.add(spine)
                    if (got.isNotEmpty()) {
                        keep(spine, config, got, lang)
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
                // not a newer one started for the same chapter (다시 번역)
                if (running[spine] === coroutineContext[Job]) running.remove(spine)
            }
            // 미리 번역: the next chapter only, while this one is read — never the one after it
            val next = spine + 1
            if (ahead && on && spine == current && next < paths.size && running[next]?.isActive != true) ensure(paths, next)
        }
    }

    private fun config(): AiConfig? = AiPrefs.active(app)?.takeIf { it.model.isNotBlank() }

    private fun paragraphs(paths: List<String>, spine: Int, lang: TranslateLang): List<String>? = runCatching {
        ChapterTranslator.paragraphs(File(store.contentDir(bookId), paths[spine]).readText(), lang)
    }.getOrNull()

    /** One request, its tokens counted for the service that answered. */
    private fun asker(config: AiConfig): suspend (AiPrompt) -> AiReply = { prompt ->
        AiClient.ask(config, prompt).also { AiPrefs.addTokens(app, config.service, it.tokens) }
    }

    /** What has been paid for is written even if the reader is left just then. */
    private suspend fun keep(spine: Int, config: AiConfig, items: Map<String, String>, lang: TranslateLang) {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { cache.add(bookId, spine, config.model, items, lang.code) }
        }
    }

    companion object {
        private const val SEEN = "tr_seen"
        private const val AHEAD = "tr_ahead"
        private const val LAST_LANG = "tr_lang_last"
        fun langKey(bookId: String) = "tr_lang_$bookId"
        fun onKey(bookId: String) = "tr_on_$bookId"
        fun pairKey(bookId: String) = "tr_pair_$bookId"
        fun usedKey(bookId: String) = "tr_used_$bookId"
    }
}

/** 110: shown once, the first time 번역해서 읽기 is turned on. */
@androidx.compose.runtime.Composable
internal fun TranslateFirstDialog(onYes: () -> Unit, onNo: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onNo,
        title = { com.oasisreader.app.ui.Text("🌏 번역해서 읽기") },
        text = {
            com.oasisreader.app.ui.Text(
                "AI 연결의 유료 API로 장 단위로 번역해요. 요금은 서비스와 모델마다 다르니, 반드시 AI 연결의 사용량과 서비스 콘솔의 지출을 확인하면서 쓰세요.\n\n" +
                    "지금 쪽만 가볍게 보려면 글자를 길게 눌러 [쪽 전체] → [찾아보기]로 파파고 같은 번역 앱을 쓸 수 있어요.",
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onYes) { com.oasisreader.app.ui.Text("켜기") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onNo) { com.oasisreader.app.ui.Text("취소") } },
    )
}

/** 110: going to a chapter that is not translated yet (미리 번역 off, or further away). */
@androidx.compose.runtime.Composable
internal fun TranslateNextDialog(onTranslate: () -> Unit, onOriginal: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        text = { com.oasisreader.app.ui.Text("이 장도 번역할까요?", style = androidx.compose.material3.MaterialTheme.typography.bodyLarge) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onTranslate) { com.oasisreader.app.ui.Text("번역") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onOriginal) { com.oasisreader.app.ui.Text("원문으로") } },
    )
}

/** 110: the language this book is translated into. */
@androidx.compose.runtime.Composable
internal fun TranslateLangDialog(
    current: TranslateLang, onPick: (TranslateLang) -> Unit, onDismiss: () -> Unit, title: String = "번역 언어",
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { com.oasisreader.app.ui.Text(title) },
        text = {
            androidx.compose.foundation.layout.Column {
                for (l in TranslateLang.entries) {
                    androidx.compose.foundation.layout.Row(
                        androidx.compose.ui.Modifier.fillMaxWidth().clickable { onPick(l) },
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = l == current, onClick = { onPick(l) })
                        com.oasisreader.app.ui.Text(l.label)
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { com.oasisreader.app.ui.Text("닫기") } },
    )
}
