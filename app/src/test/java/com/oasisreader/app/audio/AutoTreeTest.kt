package com.oasisreader.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTreeTest {
    private fun row(id: String, read: Long?, added: Long = 0, title: String = id) = AutoTree.Row(id, title, null, read, added)

    @Test fun recentPutsHeardFirstThenNewestAdded() {
        val rows = listOf(row("a", null, 5), row("b", 10), row("c", 30), row("d", null, 9))
        assertEquals(listOf("c", "b", "d", "a"), AutoTree.recent(rows).map { it.id })
    }

    @Test fun lastHeardIsNullWhenNothingWasHeard() {
        assertNull(AutoTree.lastHeard(listOf(row("a", null), row("b", null))))
        assertEquals("b", AutoTree.lastHeard(listOf(row("a", 1), row("b", 2)))?.id)
    }

    @Test fun rootHasResumeOnlyWhenSomethingWasHeard() {
        assertEquals(listOf("lib", "dl"), AutoTree.root(emptyList()).map { it.id })
        val n = AutoTree.root(listOf(row("a", 1, title = "책")))
        assertEquals(listOf("resume", "lib", "dl"), n.map { it.id })
        assertTrue(n[0].playable && !n[0].browsable)
        assertEquals("책", n[0].subtitle)
        assertTrue(n[1].browsable && n[2].browsable)
    }

    @Test fun booksAreFoldersInRecentOrder() {
        val n = AutoTree.books(listOf(row("a", 1), row("b", 2)))
        assertEquals(listOf("book:b", "book:a"), n.map { it.id })
        assertTrue(n.all { it.browsable && !it.playable && it.artRowId != null })
    }

    @Test fun insideABookResumeThenChapters() {
        val n = AutoTree.chapters("ab_s_1", listOf("서문", " ", "끝"))
        assertEquals(listOf("play:ab_s_1", "ch:ab_s_1:0", "ch:ab_s_1:1", "ch:ab_s_1:2"), n.map { it.id })
        assertEquals(listOf("▶ 이어 듣기", "서문", "2", "끝"), n.map { it.title })
        assertTrue(n.all { it.playable && !it.browsable })
    }

    @Test fun parseReadsWhatTheTreeMakes() {
        assertEquals(AutoTree.Target.Resume, AutoTree.parse("resume"))
        assertEquals(AutoTree.Target.Play("ab_s_1"), AutoTree.parse(AutoTree.play("ab_s_1")))
        assertEquals(AutoTree.Target.Chapter("ab_s_1", 7), AutoTree.parse(AutoTree.chapter("ab_s_1", 7)))
        // an id with a colon of its own keeps it
        assertEquals(AutoTree.Target.Chapter("a:b", 2), AutoTree.parse(AutoTree.chapter("a:b", 2)))
    }

    @Test fun parseRefusesFoldersAndStrangers() {
        for (id in listOf("root", "lib", "dl", "book:x", "ch:x", "ch::3", "ch:x:-1", "ch:x:y", "play:", "12:34", ""))
            assertNull(id, AutoTree.parse(id))
        assertEquals("x", AutoTree.bookOf("book:x"))
        assertNull(AutoTree.bookOf("play:x")); assertNull(AutoTree.bookOf("book:"))
    }

    @Test fun chapterTitlesPreferChaptersOverTracks() {
        val tracks = listOf(AudioTrack(1, "t1", 1.0), AudioTrack(2, "t2", 1.0))
        val plain = AudioBook(1, "b", null, null, tracks)
        assertEquals(listOf("t1", "t2"), AutoTree.chapterTitles(plain))
        assertEquals(listOf("가", "나", "다"), AutoTree.chapterTitles(plain.copy(chapters = listOf(AudioChapter(0, 0.0, "가"), AudioChapter(0, 5.0, "나"), AudioChapter(1, 0.0, "다")))))
    }

    @Test fun searchPutsChaptersOfTheLoadedBookBeforeBooks() {
        val a = AutoTree.Row("a", "별의 노래", "김", 1, 0)
        val b = AutoTree.Row("b", "노래하는 숲", null, null, 0)
        val n = AutoTree.search(listOf(a, b), a, listOf("서장", "노래의 시작", "끝"), "노래")
        assertEquals(listOf("ch:a:1", "book:a", "book:b"), n.map { it.id })
        assertEquals("별의 노래", n[0].subtitle)
        assertTrue(n[0].playable && !n[0].browsable)
    }

    @Test fun searchMatchesAuthorIgnoringCaseAndSkipsChaptersWithoutLoadedBook() {
        val a = AutoTree.Row("a", "책", "Kim", 1, 0)
        assertEquals(listOf("book:a"), AutoTree.search(listOf(a), null, listOf("kim장"), "KIM").map { it.id })
    }

    @Test fun searchWithBlankQueryIsEmpty() {
        val a = AutoTree.Row("a", "책", null, 1, 0)
        assertTrue(AutoTree.search(listOf(a), a, listOf("장"), "  ").isEmpty())
    }
}
