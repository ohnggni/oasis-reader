package com.oasisreader.app

import com.oasisreader.app.ai.AiEnd
import com.oasisreader.app.ai.AiPrompt
import com.oasisreader.app.ai.AiReply
import com.oasisreader.app.ai.ChapterSummarizer
import com.oasisreader.app.ai.ChapterText
import com.oasisreader.app.ai.StorySoFar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StorySoFarTest {
    // ── the current chapter up to the reader's place ──

    private val lines = (1..10).joinToString("\n") { "$it".padEnd(99, '.') }   // 10 paragraphs, 999 characters

    @Test fun upToEndsWithTheLastWholeParagraph() {
        assertEquals("", ChapterText.upTo(lines, 0f))
        assertEquals("", ChapterText.upTo(lines, 0.05f))   // still in the first paragraph
        assertEquals(lines.split('\n').take(4).joinToString("\n"), ChapterText.upTo(lines, 0.45f))
        assertEquals(lines.split('\n').take(9).joinToString("\n"), ChapterText.upTo(lines, 0.998f))
        assertEquals(lines, ChapterText.upTo(lines, 0.999f))
        assertEquals(lines, ChapterText.upTo(lines, 1f))
        assertEquals("", ChapterText.upTo("", 0.5f))
        // exactly at a paragraph's end it is in
        assertEquals(lines.substring(0, 499), ChapterText.upTo(lines, 499.5f / 999))
    }

    @Test fun aVeryLongParagraphIsCutAfterASentenceBeforeThePlace() {
        val long = "머리\n" + "열 글자짜리 문장. ".repeat(200).trim()
        val cut = ChapterText.upTo(long, 0.5f)
        assertTrue(cut.length <= long.length / 2)
        assertTrue(cut.length > long.length / 2 - 20)
        assertTrue(cut.startsWith("머리\n"))
        assertTrue(cut.endsWith("."))
        val emoji = "😀".repeat(1_000)
        for (f in listOf(0.5f, 0.5005f, 0.501f)) {
            val part = ChapterText.upTo(emoji, f)
            assertTrue(part.length <= (emoji.length * f).toInt())
            assertEquals(0, part.length % 2)
        }
    }

    // ── which chapters are to be summarized ──

    private val words = mapOf(0 to "", 1 to "하나", 2 to "둘", 4 to "넷")   // 0: a cover; 3: cannot be read

    @Test fun theEarlierChaptersWithWordsAreListedAndKeptOnesAreNotRead() = runBlocking {
        val read = ArrayList<Int>()
        val plan = StorySoFar.plan(5, kept = { if (it == 2) "둘 요약" else null }, text = { read.add(it); words[it] })
        assertEquals(listOf(StorySoFar.Chapter(1, null), StorySoFar.Chapter(2, "둘 요약"), StorySoFar.Chapter(4, null)), plan.chapters)
        assertEquals(1, plan.unread)
        assertEquals(2, plan.toMake)
        assertEquals(listOf(0, 1, 3, 4), read)
        assertEquals(StorySoFar.Plan(emptyList()), StorySoFar.plan(0, { null }, { "x" }))
    }

    @Test fun onlyTheMissingSummariesAreMadeAndKept() = runBlocking {
        val plan = StorySoFar.Plan(listOf(StorySoFar.Chapter(1, null), StorySoFar.Chapter(2, "둘 요약"), StorySoFar.Chapter(4, null)), unread = 1)
        val kept = LinkedHashMap<Int, String>()
        val steps = ArrayList<String>()
        val out = StorySoFar.fill(plan, { words[it] }, { "$it 요약" }, { i, s -> kept[i] = s }, { n, t -> steps.add("$n/$t") })
        assertEquals(StorySoFar.Filled(listOf("하나 요약", "둘 요약", "넷 요약"), left = 1), out)
        assertEquals(mapOf(1 to "하나 요약", 4 to "넷 요약"), kept)
        assertEquals(listOf("1/2", "2/2"), steps)
    }

    @Test fun whatWasMadeStaysWhenTheWorkStops() = runBlocking {
        val plan = StorySoFar.Plan(listOf(StorySoFar.Chapter(1, null), StorySoFar.Chapter(2, null), StorySoFar.Chapter(4, null)))
        for (stop in listOf(CancellationException("취소"), ChapterSummarizer.Failed("빈 답이 왔습니다"), java.io.IOException("끊김"))) {
            val kept = ArrayList<Int>()
            try {
                StorySoFar.fill(plan, { words[it] }, { if (it == "둘") throw stop else "요약" }, { i, _ -> kept.add(i) })
                fail("$stop")
            } catch (e: Exception) {
                assertEquals(stop, e)
            }
            assertEquals(listOf(1), kept)
        }
    }

    @Test fun aRefusedChapterIsLeftOut() = runBlocking {
        val plan = StorySoFar.Plan(listOf(StorySoFar.Chapter(1, null), StorySoFar.Chapter(2, null), StorySoFar.Chapter(4, null)))
        val kept = ArrayList<Int>()
        val out = StorySoFar.fill(plan, { words[it] }, { if (it == "둘") throw ChapterSummarizer.Failed("no", refused = true) else it }, { i, _ -> kept.add(i) })
        assertEquals(StorySoFar.Filled(listOf("하나", "넷"), left = 1), out)
        assertEquals(listOf(1, 4), kept)
    }

    // ── putting it together ──

    private fun reply(text: String) = AiReply(text, 1, 1, AiEnd.DONE)

    @Test fun groupsAreFewAndEven() {
        assertEquals(emptyList<List<Int>>(), ChapterSummarizer.groups(emptyList<Int>()))
        assertEquals(listOf(40), ChapterSummarizer.groups((1..40).toList()).map { it.size })
        assertEquals(listOf(20, 21), ChapterSummarizer.groups((1..41).toList()).map { it.size })
        val many = (1..130).toList()
        assertEquals(listOf(32, 33, 32, 33), ChapterSummarizer.groups(many).map { it.size })
        assertEquals(many, ChapterSummarizer.groups(many).flatten())
    }

    @Test fun aFewSummariesGoInOneRequest() = runBlocking {
        val asked = ArrayList<AiPrompt>()
        val out = ChapterSummarizer.storySoFar(listOf("가", "나"), "지금") { asked.add(it); reply("줄거리") }
        assertEquals("줄거리", out)
        assertEquals(listOf(ChapterSummarizer.story(listOf("가", "나"), "지금")), asked)
        assertEquals("[앞부분 요약]\n가\n\n나\n\n[지금 장에서 읽은 데까지]\n지금", asked[0].user)
        for (word in listOf("한국어", "5~10문장", "짐작", "머리말", "주어진 글의 내용만", "읽은 데까지")) assertTrue(word, word in asked[0].system)
        assertEquals("[지금 장에서 읽은 데까지]\n첫 장", ChapterSummarizer.story(emptyList(), "첫 장").user)
        assertEquals("[앞부분 요약]\n가", ChapterSummarizer.story(listOf("가"), "").user)
    }

    @Test fun manySummariesAreShortenedInGroupsFirst() = runBlocking {
        val earlier = (1..90).map { "요약$it" }
        val asked = ArrayList<AiPrompt>()
        val out = ChapterSummarizer.storySoFar(earlier, "") { asked.add(it); reply("묶음${asked.size}") }
        assertEquals("묶음4", out)
        assertEquals(ChapterSummarizer.groups(earlier).map { ChapterSummarizer.shorten(it) }, asked.take(3))
        assertEquals(ChapterSummarizer.story(listOf("묶음1", "묶음2", "묶음3"), ""), asked[3])
    }

    @Test fun groupsOfGroupsForAVeryLongBook() = runBlocking {
        var n = 0
        ChapterSummarizer.storySoFar(List(1_700) { "요약" }, "") { n++; reply("s") }
        assertEquals(43 + 2 + 1, n)
    }

    @Test fun aLongCurrentChapterIsSummarizedFirst() = runBlocking {
        val here = List(7) { "가".repeat(9_999) }.joinToString("\n")
        val asked = ArrayList<AiPrompt>()
        ChapterSummarizer.storySoFar(listOf("앞"), here) { asked.add(it); reply("r${asked.size}") }
        assertEquals(5, asked.size)   // three pieces, their combination, the story
        assertEquals(ChapterSummarizer.story(listOf("앞"), "r4"), asked[4])
    }

    @Test fun nothingReadIsNotAsked() = runBlocking {
        try {
            ChapterSummarizer.storySoFar(emptyList(), "") { error("asked") }
            fail()
        } catch (e: ChapterSummarizer.Failed) {
            assertEquals("아직 읽은 내용이 없습니다", e.message)
        }
    }
}
