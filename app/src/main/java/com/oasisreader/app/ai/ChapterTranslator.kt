package com.oasisreader.app.ai

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 110 번역해서 읽기: a chapter's paragraphs to Korean. No Android and no network: [translate] is
 * given the asking. The page script finds each paragraph again by its [key] (the same rule is in
 * page.js `trKey`), so a paragraph is found wherever the chapter has it; one the page can not find
 * stays as it was.
 */
object ChapterTranslator {
    /** A translation that cannot be used; the message is the short Korean reason. */
    class Failed(message: String, val refused: Boolean = false) : Exception(message)

    const val LANG = "ko"

    /** About this many characters of the book go in one request. */
    const val PIECE = 3_500

    /** Requests sent at the same time. */
    const val PARALLEL = 3

    /** Paragraphs before a piece sent along for its sense (not translated). */
    const val CONTEXT = 3

    private val SPACE = Regex("[\\s\\u00A0\\u3000]+")
    private val ZERO_WIDTH = Regex("[\\u200B-\\u200D\\u2060\\uFEFF]")

    /** How a paragraph is matched: white space as one space, invisible spaces gone. */
    fun key(text: String): String = text.replace(ZERO_WIDTH, "").replace(SPACE, " ").trim()

    /** A paragraph worth sending: it has letters, and most of them are not Korean already. */
    fun needs(text: String): Boolean {
        var letters = 0
        var korean = 0
        for (c in text) {
            if (!Character.isLetter(c)) continue
            letters++
            if (c in '가'..'힣' || c in 'ㄱ'..'ㆎ') korean++
        }
        return letters > 0 && korean * 2 < letters
    }

    /** The chapter's paragraphs to send, each once, in order. */
    fun paragraphs(html: String): List<String> =
        ChapterText.of(html).split('\n').map { key(it) }.filter { needs(it) }.distinct()

    /** [paras] in runs of at most about [max] characters (a longer paragraph is a run of its own). */
    fun pieces(paras: List<String>, max: Int = PIECE): List<IntRange> {
        val out = ArrayList<IntRange>()
        var from = 0
        var size = 0
        for (i in paras.indices) {
            val n = paras[i].length
            if (i > from && size + n > max) {
                out.add(from until i)
                from = i
                size = 0
            }
            size += n + 1
        }
        if (from < paras.size) out.add(from until paras.size)
        return out
    }

    private const val RULES =
        "책 본문을 한국어로 번역합니다. [번역할 글]의 각 줄은 [번호]로 시작하는 한 문단입니다. " +
            "같은 [번호]를 앞에 붙여 한 문단을 한 줄로, 번호 순서대로, 빠짐없이 번역만 씁니다. " +
            "문단을 합치거나 나누지 않고, 설명이나 머리말을 쓰지 않습니다. " +
            "원문의 문체와 어조를 살려 자연스러운 한국어로 옮기고, 대화는 대사답게, 사람과 곳의 이름은 한글로 일관되게 옮깁니다. " +
            "[앞 문맥]은 뜻을 잡는 데만 쓰고 번역하지 않습니다."

    fun prompt(before: List<String>, piece: List<String>): AiPrompt = AiPrompt(
        RULES,
        listOfNotNull(
            before.takeIf { it.isNotEmpty() }?.let { "[앞 문맥]\n" + it.joinToString("\n") },
            "[번역할 글]\n" + piece.mapIndexed { i, p -> "[${i + 1}] $p" }.joinToString("\n"),
        ).joinToString("\n\n"),
    )

    private val NUMBERED = Regex("^\\s*\\[(\\d{1,4})]\\s?(.*)$")

    /**
     * The answer's paragraphs by number (1-based). A line without a number goes on with the one
     * before it; a number outside 1..[count] or given twice is left out.
     */
    fun parse(reply: String, count: Int): Map<Int, String> {
        val out = LinkedHashMap<Int, StringBuilder>()
        val twice = HashSet<Int>()
        var cur: StringBuilder? = null
        for (line in reply.lines()) {
            val m = NUMBERED.find(line)
            if (m != null) {
                val n = m.groupValues[1].toInt()
                if (n !in 1..count) { cur = null; continue }
                if (out.containsKey(n)) { twice.add(n); cur = null; continue }
                cur = StringBuilder(m.groupValues[2].trim()).also { out[n] = it }
            } else if (cur != null && line.isNotBlank()) {
                if (cur.isNotEmpty()) cur.append(' ')
                cur.append(line.trim())
            }
        }
        return out.filterKeys { it !in twice }.mapValues { it.value.toString() }.filterValues { it.isNotBlank() }
    }

    /**
     * [paras] translated: original paragraph → Korean. What is in [have] is not sent again. A piece
     * whose answer misses paragraphs sends those once more on their own; what is still missing is
     * left out (the page keeps the original). [progress]: pieces done out of all.
     */
    suspend fun translate(
        paras: List<String>,
        have: Map<String, String>,
        ask: suspend (AiPrompt) -> AiReply,
        progress: (Int, Int) -> Unit = { _, _ -> },
        parallel: Int = PARALLEL,
    ): Map<String, String> {
        val todo = paras.filter { it !in have }
        if (todo.isEmpty()) return emptyMap()
        val ranges = pieces(todo)
        val done = AtomicInteger(0)
        val gate = Semaphore(parallel.coerceAtLeast(1))
        progress(0, ranges.size)
        val results = coroutineScope {
            ranges.map { r ->
                async {
                    gate.withPermit {
                        val piece = todo.subList(r.first, r.last + 1)
                        val before = before(paras, piece.first())
                        val got = once(before, piece, ask).toMutableMap()
                        val missing = piece.filter { it !in got }
                        if (missing.isNotEmpty() && piece.size > 1) {
                            for (p in missing) got.putAll(once(before(paras, p), listOf(p), ask))
                        }
                        progress(done.incrementAndGet(), ranges.size)
                        got
                    }
                }
            }.awaitAll()
        }
        val out = LinkedHashMap<String, String>()
        results.forEach { out.putAll(it) }
        return out
    }

    private fun before(paras: List<String>, first: String): List<String> {
        val at = paras.indexOf(first)
        return if (at <= 0) emptyList() else paras.subList((at - CONTEXT).coerceAtLeast(0), at)
    }

    private suspend fun once(before: List<String>, piece: List<String>, ask: suspend (AiPrompt) -> AiReply): Map<String, String> {
        val r = ask(prompt(before, piece))
        if (r.end == AiEnd.REFUSED) throw Failed("이 내용은 번역해 주지 않았습니다", refused = true)
        val got = parse(r.text, piece.size)
        // a single paragraph may come back without its number
        if (got.isEmpty() && piece.size == 1 && r.text.isNotBlank() && r.end == AiEnd.DONE) {
            return mapOf(piece[0] to key(r.text))
        }
        return got.mapKeys { piece[it.key - 1] }.mapValues { key(it.value) }
    }
}
