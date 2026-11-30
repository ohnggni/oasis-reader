package com.oasisreader.app

import com.oasisreader.app.ai.AiEnd
import com.oasisreader.app.ai.AiPrompt
import com.oasisreader.app.ai.AiReply
import com.oasisreader.app.ai.ChapterTranslator
import com.oasisreader.app.ai.TranslateLang
import com.oasisreader.app.ai.TranslationCache
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.Collections

class ChapterTranslateTest {
    private fun reply(text: String, end: AiEnd = AiEnd.DONE) = AiReply(text, 1, 1, end)

    /** Answers every numbered line of the piece as "KO:<original>", except [drop]. */
    private fun echo(drop: Set<String> = emptySet(), asked: MutableList<AiPrompt>? = null): suspend (AiPrompt) -> AiReply = { p ->
        asked?.add(p)
        val lines = p.user.substringAfter("[번역할 글]\n").lines()
        reply(lines.mapNotNull { l ->
            val m = Regex("^\\[(\\d+)] (.*)$").find(l) ?: return@mapNotNull null
            if (m.groupValues[2] in drop) null else "[${m.groupValues[1]}] KO:${m.groupValues[2]}"
        }.joinToString("\n"))
    }

    @Test fun keyFoldsSpaces() {
        assertEquals("a b c", ChapterTranslator.key("  a \n b​ \t c "))
    }

    @Test fun onlyForeignLettersAreSent() {
        assertTrue(ChapterTranslator.needs("He said, \"Go.\""))
        assertFalse(ChapterTranslator.needs("***"))
        assertFalse(ChapterTranslator.needs("12."))
        assertFalse(ChapterTranslator.needs("이미 한국어로 된 문단, with"))
        assertTrue(ChapterTranslator.needs("日本語の文"))
    }

    @Test fun eachLanguageKnowsItsOwnText() {
        assertTrue(TranslateLang.JA.already("これは日本語の文です。"))
        assertFalse(TranslateLang.JA.already("This is English."))
        assertTrue(TranslateLang.ZH_HANS.already("这是中文的句子。"))
        assertFalse(TranslateLang.ZH_HANS.already("これは日本語の文です。"))
        assertFalse(TranslateLang.EN.already("Hello there."))   // Latin letters cannot be told apart
        assertTrue(TranslateLang.EN.already("* * *"))
        assertTrue(ChapterTranslator.needs("한국어 문단", TranslateLang.EN))
        assertFalse(ChapterTranslator.needs("한국어 문단", TranslateLang.KO))
        assertEquals(TranslateLang.ZH_HANT, TranslateLang.of("zh-Hant"))
        assertNull(TranslateLang.of("xx"))
    }

    @Test fun aBookAlreadyInTheLanguageIsLeftAlone() {
        assertTrue(TranslateLang.EN.sameAsBook("en-US", "It was a dark and stormy night."))
        assertFalse(TranslateLang.EN.sameAsBook("en", "한국어로 된 책인데 언어가 잘못 적혔다."))   // wrong dc:language
        assertFalse(TranslateLang.EN.sameAsBook("fr", "C'était une nuit sombre."))
        assertFalse(TranslateLang.EN.sameAsBook(null, "Hello."))
        assertFalse(TranslateLang.KO.sameAsBook("ko", "한국어"))   // told by the letters instead (already)
        assertTrue(TranslateLang.FR.sameAsBook("fr_FR", "C'était une nuit sombre et orageuse."))
    }

    @Test fun summariesAndAnswersFollowTheirLanguage() {
        assertTrue(com.oasisreader.app.ai.ChapterSummarizer.whole("x", TranslateLang.EN).system.contains("영어로, 주어진 글의 내용만 요약합니다"))
        assertTrue(com.oasisreader.app.ai.ChapterSummarizer.story(emptyList(), "x", TranslateLang.JA).system.contains("일본어로, 주어진 글의 내용만 씁니다. 주어진 글에 대해"))
        val q = com.oasisreader.app.ai.BookQuestion.prompt("", "x", emptyList(), "누구?", TranslateLang.FR).system
        assertTrue(q.startsWith("읽는 사람의 질문에 답합니다. 프랑스어로,"))
        assertTrue(q.contains("\"${TranslateLang.FR.notYet}\"라고만 답합니다"))
        assertTrue(com.oasisreader.app.ai.ChapterSummarizer.whole("x").system.contains("한국어로,"))
    }

    @Test fun summariesAreKeptPerLanguage() {
        val dir = Files.createTempDirectory("sum").toFile()
        try {
            val c = com.oasisreader.app.ai.SummaryCache(dir)
            c.write("b", 2, com.oasisreader.app.ai.SummaryCache.Saved("m", "요약"))
            c.write("b", 2, com.oasisreader.app.ai.SummaryCache.Saved("m", "summary"), TranslateLang.EN)
            assertEquals("요약", c.read("b", 2)?.text)
            assertEquals("summary", c.read("b", 2, TranslateLang.EN)?.text)
            assertTrue(java.io.File(dir, "ai/b/sum_2.txt").isFile)   // the old name stays for Korean
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun theRulesNameTheLanguage() {
        val ko = ChapterTranslator.rules(TranslateLang.KO)
        assertTrue(ko.startsWith("한국어로 번역합니다."))
        assertTrue(ko.contains("이름은 한글로"))
        val en = ChapterTranslator.prompt(emptyList(), listOf("가."), TranslateLang.EN).system
        assertTrue(en.startsWith("영어로 번역합니다."))
        assertTrue(en.contains("자연스러운 영어로") && en.contains("이름은 영어 표기로"))
    }

    @Test fun paragraphsOfAChapter() {
        val html = """<body><h1>Chapter 1</h1><p>First
 <em>line</em>.</p><p>* * *</p><p>First line.</p><p>한국어</p><p>Two<br/>parts</p></body>"""
        assertEquals(listOf("Chapter 1", "First line.", "Two", "parts"), ChapterTranslator.paragraphs(html))
    }

    @Test fun piecesStayUnderTheSize() {
        val paras = listOf("a".repeat(40), "b".repeat(40), "c".repeat(40), "d".repeat(200), "e")
        assertEquals(listOf(0..1, 2..2, 3..3, 4..4), ChapterTranslator.pieces(paras, max = 100))
        assertEquals(listOf(0..4), ChapterTranslator.pieces(paras, max = 10_000))
        assertTrue(ChapterTranslator.pieces(emptyList()).isEmpty())
    }

    @Test fun parseReadsNumbersAndJoinsBrokenLines() {
        val got = ChapterTranslator.parse("머리말\n[1] 하나\n이어짐\n\n[2]둘\n[9] 밖\n[3] 셋\n[3] 다시", 3)
        assertEquals(mapOf(1 to "하나 이어짐", 2 to "둘"), got)
    }

    @Test fun promptNumbersThePieceAndGivesContext() {
        val p = ChapterTranslator.prompt(listOf("Before."), listOf("One.", "Two."))
        assertEquals("[앞 문맥]\nBefore.\n\n[번역할 글]\n[1] One.\n[2] Two.", p.user)
        assertEquals("[번역할 글]\n[1] One.", ChapterTranslator.prompt(emptyList(), listOf("One.")).user)
    }

    @Test fun translateKeepsOrderAndSkipsWhatIsKept() = runBlocking {
        val asked = Collections.synchronizedList(ArrayList<AiPrompt>())
        val paras = (1..20).map { "Paragraph number $it " + "x".repeat(300) }
        val out = ChapterTranslator.translate(paras, have = mapOf(paras[0] to "있음"), ask = echo(asked = asked))
        assertEquals(paras.drop(1), out.keys.toList())
        assertEquals("KO:${paras[5]}", out[paras[5]])
        assertTrue(asked.size > 1)
        assertTrue(asked.none { it.user.substringAfter("[번역할 글]").contains(paras[0]) })
    }

    @Test fun missingParagraphsAreAskedAgainAlone() = runBlocking {
        val paras = listOf("One.", "Two.", "Three.")
        var first = true
        val asked = ArrayList<AiPrompt>()
        val ask: suspend (AiPrompt) -> AiReply = { p ->
            if (first) { first = false; echo(drop = setOf("Two."), asked = asked)(p) } else echo(asked = asked)(p)
        }
        val out = ChapterTranslator.translate(paras, emptyMap(), ask)
        assertEquals(mapOf("One." to "KO:One.", "Two." to "KO:Two.", "Three." to "KO:Three."), out)
        assertEquals(2, asked.size)
        assertEquals("[앞 문맥]\nOne.\n\n[번역할 글]\n[1] Two.", asked[1].user)
    }

    @Test fun aSingleParagraphMayComeBackWithoutItsNumber() = runBlocking {
        val out = ChapterTranslator.translate(listOf("Hi."), emptyMap(), { reply("안녕.\n") })
        assertEquals(mapOf("Hi." to "안녕."), out)
    }

    @Test(expected = ChapterTranslator.Failed::class)
    fun aRefusalStops(): Unit = runBlocking {
        ChapterTranslator.translate(listOf("Hi."), emptyMap(), { reply("", AiEnd.REFUSED) })
        Unit
    }

    @Test fun cacheAddsAndReads() {
        val dir = Files.createTempDirectory("tr").toFile()
        try {
            val c = TranslationCache(dir)
            assertNull(c.read("b1", 3))
            c.add("b1", 3, "m1", mapOf("A." to "가."))
            val s = c.add("b1", 3, "m2", mapOf("B." to "나."))
            assertEquals(mapOf("A." to "가.", "B." to "나."), s.items)
            assertEquals(s, c.read("b1", 3))
            assertTrue(c.complete(s, listOf("A.", "B.")))
            assertFalse(c.complete(s, listOf("A.", "C.")))
            assertTrue(java.io.File(dir, "ai/b1/tr_ko_3.json").isFile)
            c.remove("b1", 3)
            assertNull(c.read("b1", 3))
            c.add("b1", 3, "m", mapOf("가." to "A."), lang = "en")
            assertNull(c.read("b1", 3))   // another language is kept apart
            assertEquals(mapOf("가." to "A."), c.read("b1", 3, "en")?.items)
        } finally {
            dir.deleteRecursively()
        }
    }
}
