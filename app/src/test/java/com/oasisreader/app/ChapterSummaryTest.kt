package com.oasisreader.app

import com.oasisreader.app.ai.AiEnd
import com.oasisreader.app.ai.AiPrompt
import com.oasisreader.app.ai.AiReply
import com.oasisreader.app.ai.ChapterSummarizer
import com.oasisreader.app.ai.ChapterText
import com.oasisreader.app.ai.SummaryCache
import com.oasisreader.app.epub.TxtBook
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ChapterSummaryTest {
    // ── the chapter as text ──

    @Test fun paragraphsBecomeLines() {
        val html = """<?xml version="1.0"?><html><head><title>제목</title><style>p{}</style></head>
<body class="a">
  <h1>1장</h1>
  <div><p>첫
 <em>문</em>단&nbsp;입니다.</p>

  <p></p><p>둘째&#44; &amp; &lt;끝&gt;<br/>다음 줄<BR>또</p></div>
  <ul><li>하나</li><li>둘</li></ul><blockquote>인용</blockquote>마지막
</body></html>"""
        assertEquals("1장\n첫 문단 입니다.\n둘째, & <끝>\n다음 줄\n또\n하나\n둘\n인용\n마지막", ChapterText.of(html))
    }

    @Test fun codeAndCommentsAreLeftOut() {
        val html = """<body><script src="a.js"/><p>가</p><script type="text/javascript">var x = "<p>x</p>";</script>
<!-- <p>주석</p> --><style type="text/css">.a{}</style><p>나</p></body>"""
        assertEquals("가\n나", ChapterText.of(html))
    }

    @Test fun aChapterWithOnlyAPictureHasNoText() {
        assertEquals("", ChapterText.of("""<body><div><img src="a.jpg" alt="표지"/></div></body>"""))
    }

    @Test fun aTextBookChapterReadsTheSame() {
        val dir = Files.createTempDirectory("txt").toFile()
        try {
            val src = File(dir, "a.txt").apply { writeText("제1화\n첫 줄 <대사> & 끝\n\n  둘째 줄\n제2화\n셋\n제3화\n넷\n") }
            TxtBook.write(src, File(dir, "book"), "책")
            val chapter = File(dir, "book/OEBPS/c00001.xhtml").readText()
            assertEquals("제1화\n첫 줄 <대사> & 끝\n둘째 줄", ChapterText.of(chapter))
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── long chapters ──

    @Test fun aUsualChapterIsOnePiece() {
        val text = "가".repeat(36_000)
        assertEquals(listOf(text), ChapterText.split(text))
    }

    @Test fun longTextIsCutBetweenParagraphs() {
        val lines = (1..10).map { "$it".padEnd(30, '.') }
        val pieces = ChapterText.split(lines.joinToString("\n"), max = 100)
        assertTrue(pieces.size > 1)
        assertTrue(pieces.all { it.length <= 120 })
        assertEquals(lines, pieces.flatMap { it.split('\n') })
    }

    @Test fun aShortTailJoinsThePieceBefore() {
        val text = listOf("a".repeat(60), "b".repeat(39), "c".repeat(60), "d".repeat(39), "e".repeat(10)).joinToString("\n")
        val pieces = ChapterText.split(text, max = 100)
        assertEquals(2, pieces.size)
        assertTrue(pieces[1].endsWith("e".repeat(10)))
    }

    @Test fun oneHugeParagraphIsCutAfterASentence() {
        val text = "열 글자짜리 문장. ".repeat(40).trim()
        val pieces = ChapterText.split(text, max = 100)
        assertTrue(pieces.all { it.length <= 120 })
        assertTrue(pieces.dropLast(1).all { it.endsWith(".") })
        assertEquals(text.replace(" ", ""), pieces.joinToString("").replace(" ", "").replace("\n", ""))
        // no sentence end, no space: cut anyway, but never through a surrogate pair
        val emoji = "😀".repeat(150)
        val cut = ChapterText.split(emoji, max = 99)
        assertTrue(cut.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
        assertEquals(emoji, cut.joinToString("").replace("\n", ""))
    }

    // ── the requests ──

    private fun reply(text: String, end: AiEnd = AiEnd.DONE) = AiReply(text, 1, 1, end)

    @Test fun oneRequestForAUsualChapter() = runBlocking {
        val asked = ArrayList<AiPrompt>()
        val steps = ArrayList<String>()
        val out = ChapterSummarizer.summarize("본문", { asked.add(it); reply("요약") }, { n, t -> steps.add("$n/$t") })
        assertEquals("요약", out)
        assertEquals(listOf(ChapterSummarizer.whole("본문")), asked)
        assertTrue(steps.isEmpty())
        for (word in listOf("한국어", "3~6문장", "등장인물", "짐작", "머리말")) assertTrue(word, word in asked[0].system)
    }

    @Test fun aLongChapterIsSummarizedInPiecesThenCombined() = runBlocking {
        val text = List(7) { "가".repeat(9_999) }.joinToString("\n")   // three lines fill a piece
        val pieces = ChapterText.split(text)
        assertEquals(3, pieces.size)
        val asked = ArrayList<AiPrompt>()
        val steps = ArrayList<String>()
        val out = ChapterSummarizer.summarize(text, { asked.add(it); reply("부분${asked.size}") }, { n, t -> steps.add("$n/$t") })
        assertEquals("부분4", out)
        assertEquals(pieces, asked.take(3).map { it.user })
        assertEquals(ChapterSummarizer.combine(listOf("부분1", "부분2", "부분3")), asked[3])
        assertEquals(listOf("1/4", "2/4", "3/4", "4/4"), steps)
    }

    @Test fun answersThatCannotBeShown() = runBlocking {
        suspend fun why(r: AiReply) = try {
            ChapterSummarizer.summarize("본문", { r })
        } catch (e: ChapterSummarizer.Failed) {
            e.message
        }
        assertEquals("이 내용은 요약해 주지 않았습니다", why(reply("일부", AiEnd.REFUSED)))
        assertEquals("답이 끝나기 전에 잘렸습니다", why(reply("", AiEnd.CUT)))
        assertEquals("빈 답이 왔습니다", why(reply(" ")))
        assertEquals("잘린 요약", why(reply("잘린 요약", AiEnd.CUT)))
    }

    // ── kept summaries ──

    @Test fun summariesAreKeptPerBookAndChapterAndGoWithTheBook() {
        val files = Files.createTempDirectory("files").toFile()
        try {
            val cache = SummaryCache(files)
            assertNull(cache.read("b1", 3))
            cache.write("b1", 3, SummaryCache.Saved("model-x", "첫 줄\n둘째 줄"))
            cache.write("b2", 3, SummaryCache.Saved("m", "다른 책"))
            assertTrue(File(files, "ai/b1/sum_3.txt").isFile)
            assertEquals(SummaryCache.Saved("model-x", "첫 줄\n둘째 줄"), cache.read("b1", 3))
            assertNull(cache.read("b1", 4))
            cache.forget("b1")
            assertNull(cache.read("b1", 3))
            assertEquals("다른 책", cache.read("b2", 3)?.text)
        } finally {
            files.deleteRecursively()
        }
    }
}
