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
import com.oasisreader.app.ai.BookQuestion
import com.oasisreader.app.ai.ChapterSummarizer
import com.oasisreader.app.ai.ChapterText
import com.oasisreader.app.ai.StorySoFar
import com.oasisreader.app.ai.SummaryCache
import com.oasisreader.app.data.BookStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** ✨ AI: what the card shows, and the work behind it. Leaving the reader stops it ([scope]). */
internal class ReaderAi(
    private val app: Context, private val store: BookStore, private val bookId: String, private val scope: CoroutineScope,
) {
    enum class Kind { CHAPTER, STORY, ASK }

    /** Where the reader was when the card was opened: the chapter files in order, which one, how far into it. */
    data class Place(val paths: List<String>, val spine: Int, val fraction: Float)

    /** The card. [text] is the answer on hand (kept on screen if asking again fails). */
    data class Card(
        val kind: Kind, val place: Place, val title: String,
        val busy: Boolean = false, val text: String? = null, val note: String? = null,
        val error: String? = null, val step: String? = null,
        /** How many earlier chapter summaries are to be made, while [만들기] is waited for. */
        val toMake: Int? = null,
        /** 묻기: the questions answered in this card, and the one still without an answer. */
        val talk: List<BookQuestion.Turn> = emptyList(), val asking: String? = null,
    )

    /** A story told while this book is open: 묻기 uses it again instead of making another. */
    private data class Told(val spine: Int, val fraction: Float, val chars: Int, val story: String, val note: String?) {
        /** Only for the same chapter and not further back: it must not tell what is still ahead. */
        fun covers(place: Place) = spine == place.spine && fraction <= place.fraction
    }

    var card by mutableStateOf<Card?>(null)
        private set
    /** 묻기: the question being typed. */
    var draft by mutableStateOf("")
    private var job: Job? = null
    private var told: Told? = null
    private val cache = SummaryCache(app.filesDir)

    /** The language 요약 · 줄거리 · 묻기 answer in (per book; a new book starts with the last one chosen). */
    var lang by mutableStateOf(
        com.oasisreader.app.ai.TranslateLang.of(AiPrefs.of(app).getString("ans_lang_$bookId", null))
            ?: com.oasisreader.app.ai.TranslateLang.of(AiPrefs.of(app).getString("ans_lang_last", null))
            ?: com.oasisreader.app.ai.TranslateLang.DEFAULT,
    )
        private set
    /** The language of the work running now (a change meanwhile does not mix them). */
    private var using = lang

    fun changeLang(value: com.oasisreader.app.ai.TranslateLang) {
        if (value == lang) return
        lang = value
        told = null
        AiPrefs.of(app).edit().putString("ans_lang_$bookId", value.code).putString("ans_lang_last", value.code).apply()
    }

    /** 이 장 요약: shows the kept summary of this chapter; asks for one only when there is none. */
    fun openChapter(place: Place, title: String) {
        job?.cancel()
        job = scope.launch {
            val saved = kept(place.spine)
            val new = Card(Kind.CHAPTER, place, title)
            if (saved != null) card = new.copy(text = saved)
            else {
                val asked = new.copy(busy = true)
                card = asked
                work(asked)
            }
        }
    }

    /** 여기까지 줄거리: made anew each time (the chapter summaries it is made from are kept). */
    fun openStory(place: Place) = start(Card(Kind.STORY, place, "여기까지 줄거리"))

    /** 묻기: an empty card; nothing is sent until a question is. */
    fun openAsk(place: Place) {
        job?.cancel()
        draft = ""
        card = Card(Kind.ASK, place, "묻기")
    }

    /** [보내기] */
    fun send() {
        val now = card ?: return
        val question = draft.trim()
        if (now.kind != Kind.ASK || now.busy || question.isEmpty()) return
        draft = ""
        start(now.copy(asking = question))
    }

    /** [다시]: a new answer about the same place. */
    fun again() {
        card?.let { start(it) }
    }

    /** [만들기]: yes to making the earlier chapters' summaries. */
    fun make() {
        card?.let { start(it, confirmed = true) }
    }

    /** [취소]: back to the answer there was, or the card goes. 묻기 keeps its card and gets the question back. */
    fun cancel() {
        job?.cancel()
        val now = card ?: return
        card = when {
            now.kind == Kind.ASK -> {
                draft = now.asking.orEmpty()
                now.copy(busy = false, step = null, asking = null)
            }
            now.text != null -> now.copy(busy = false, step = null)
            else -> null
        }
    }

    fun close() {
        job?.cancel()
        card = null
        draft = ""
    }

    /**
     * A tap on the page (or a page key): closes the card, unless that would throw something away —
     * an answer being made, or a conversation or a typed question that is kept nowhere.
     */
    fun tapOutside() {
        val now = card ?: return
        val talking = now.kind == Kind.ASK && (now.talk.isNotEmpty() || now.asking != null || draft.isNotBlank())
        if (!now.busy && !talking) close()
    }

    private fun start(from: Card, confirmed: Boolean = false) {
        job?.cancel()
        val asked = from.copy(busy = true, error = null, step = null, toMake = null)
        card = asked
        job = scope.launch { work(asked, confirmed) }
    }

    private suspend fun work(asked: Card, confirmed: Boolean = false) {
        fun fail(reason: String) {
            if (asked.kind == Kind.ASK) draft = asked.asking.orEmpty()   // to send again
            card = asked.copy(busy = false, error = reason, asking = null)
        }
        val config = AiPrefs.active(app) ?: return fail("AI 연결이 꺼져 있습니다")
        if (config.model.isBlank()) return fail("AI 연결에 모델이 없습니다")
        using = lang
        try {
            when (asked.kind) {
                Kind.CHAPTER -> chapter(asked, config)
                Kind.STORY -> story(asked, config, confirmed)
                Kind.ASK -> question(asked, config, confirmed)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Unreadable) {
            fail("장을 읽지 못했습니다")
        } catch (e: ChapterSummarizer.Failed) {
            fail(e.message.orEmpty())
        } catch (e: Exception) {
            fail(AiClient.reason(config.service, e))
        }
    }

    private suspend fun chapter(asked: Card, config: AiConfig) {
        val spine = asked.place.spine
        val text = words(asked.place, spine) ?: throw Unreadable()
        if (text.isBlank()) throw ChapterSummarizer.Failed("요약할 글이 없습니다")
        val summary = ChapterSummarizer.summarize(
            text, asker(config),
            progress = { n, total -> card = asked.copy(step = "$n/$total") },
            lang = using,
        )
        keep(spine, config, summary)
        card = asked.copy(busy = false, text = summary)
    }

    private suspend fun story(asked: Card, config: AiConfig, confirmed: Boolean) {
        val story = tell(asked, config, confirmed, readSoFar(asked.place)) ?: return
        card = asked.copy(busy = false, text = story.story, note = story.note)
    }

    private suspend fun question(asked: Card, config: AiConfig, confirmed: Boolean) {
        val question = asked.asking ?: return
        val place = asked.place
        val here = readSoFar(place)
        // in the first chapter there is nothing before the text that is sent, unless that is too long to send whole
        val story = told?.takeIf { it.covers(place) && BookQuestion.reaches(it.chars, here.length) }
            ?: if (place.spine > 0 || BookQuestion.isCut(here)) tell(asked, config, confirmed, here) ?: return else null
        if (story?.story.isNullOrBlank() && here.isBlank()) throw ChapterSummarizer.Failed("아직 읽은 내용이 없습니다")
        val reply = asker(config)(BookQuestion.prompt(story?.story.orEmpty(), here, asked.talk, question, using))
        val turn = BookQuestion.Turn(question, BookQuestion.answer(reply))
        card = asked.copy(busy = false, asking = null, talk = asked.talk + turn, note = story?.note)
    }

    /** The current chapter's text up to the reader's place. */
    private suspend fun readSoFar(place: Place): String =
        ChapterText.upTo(words(place, place.spine) ?: throw Unreadable(), place.fraction)

    /**
     * 여기까지 줄거리 for the card's place: the earlier chapters' summaries (made where missing) put
     * together with [here]. Null when so many are missing that [만들기] is asked first — the card
     * then says so. For 묻기 with nothing to tell from earlier chapters the story is empty.
     */
    private suspend fun tell(asked: Card, config: AiConfig, confirmed: Boolean, here: String): Told? {
        val place = asked.place
        val plan = StorySoFar.plan(place.spine, kept = { kept(it) }, text = { words(place, it) })
        if (!confirmed && plan.toMake > StorySoFar.ASK_FIRST) {
            card = asked.copy(busy = false, toMake = plan.toMake)
            return null
        }
        if (asked.kind == Kind.ASK && plan.chapters.isEmpty() && !BookQuestion.isCut(here)) {
            return Told(place.spine, place.fraction, here.length, "", null)
        }
        val ask = asker(config)
        val earlier = StorySoFar.fill(
            plan,
            text = { words(place, it) },
            make = { ChapterSummarizer.summarize(it, ask, lang = using) },
            keep = { spine, summary -> keep(spine, config, summary) },
            progress = { n, total -> card = asked.copy(step = "$n/$total") },
        )
        card = asked   // the chapters are done: what is left has no count
        val story = ChapterSummarizer.storySoFar(earlier.summaries, here, ask, using)
        val note = if (earlier.left > 0) "요약하지 못한 장 ${earlier.left}개는 빠졌어요" else null
        return Told(place.spine, place.fraction, here.length, story, note).also { told = it }
    }

    private class Unreadable : Exception()

    /** One request, its tokens counted for the service that answered. */
    private fun asker(config: AiConfig): suspend (AiPrompt) -> AiReply = { prompt ->
        AiClient.ask(config, prompt).also { AiPrefs.addTokens(app, config.service, it.tokens) }
    }

    /** A chapter file as search reads it, as text; null when it cannot be read. */
    private suspend fun words(place: Place, spine: Int): String? = withContext(Dispatchers.IO) {
        runCatching { ChapterText.of(File(store.contentDir(bookId), place.paths[spine]).readText()) }.getOrNull()
    }

    private suspend fun kept(spine: Int): String? = withContext(Dispatchers.IO) { cache.read(bookId, spine, using)?.text }

    /** A summary that has been paid for is written even if the card is closed just then. */
    private suspend fun keep(spine: Int, config: AiConfig, summary: String) {
        withContext(NonCancellable + Dispatchers.IO) {
            // not keeping it is no reason to hide it
            runCatching { cache.write(bookId, spine, SummaryCache.Saved(config.model, summary), using) }
        }
    }
}
