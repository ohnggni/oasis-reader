package com.oasisreader.app

import com.oasisreader.app.data.KavitaSearch
import com.oasisreader.app.data.MetaPage
import com.oasisreader.app.data.MetaSeries
import com.oasisreader.app.data.OpdsPageUrls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class KavitaSearchTest {
    private val root = "https://k.example/api/opds/-kavita-key-"

    @Test fun libraryOfReadsTheLibraryNumber() {
        assertEquals(3, KavitaSearch.libraryOf("$root/libraries/3"))
        assertEquals(3, KavitaSearch.libraryOf("$root/libraries/3?pageNumber=2"))
        assertEquals(12, KavitaSearch.libraryOf("$root/libraries/12?pageNumber=1&x=2"))
        assertEquals(3, KavitaSearch.libraryOf("$root/libraries/3/"))
        assertEquals(3, KavitaSearch.libraryOf("$root/Libraries/3#top"))
    }

    @Test fun libraryOfRefusesOthers() {
        assertNull(KavitaSearch.libraryOf(root))
        assertNull(KavitaSearch.libraryOf("$root/libraries"))
        assertNull(KavitaSearch.libraryOf("$root/libraries?pageNumber=1"))
        assertNull(KavitaSearch.libraryOf("$root/libraries/abc"))
        assertNull(KavitaSearch.libraryOf("$root/series/3"))
        assertNull(KavitaSearch.libraryOf("$root/libraries/3x"))
    }

    @Test fun innermostLibraryWins() {
        assertNull(KavitaSearch.libraryStep(listOf(root)))
        assertEquals(1, KavitaSearch.libraryStep(listOf(root, "$root/libraries/3", "$root/series/9")))
        assertEquals(2, KavitaSearch.libraryStep(listOf(root, "$root/libraries/3", "$root/libraries/5?pageNumber=1")))
    }

    @Test fun urlRoundTrips() {
        for (q in listOf(KavitaSearch.Query(3, "개코"), KavitaSearch.Query(null, "a b&c=d+e%"), KavitaSearch.Query(7, "x", 4)))
            assertEquals(q, KavitaSearch.parse(KavitaSearch.url(q)))
    }

    @Test fun parseRefusesStrangers() {
        assertNull(KavitaSearch.parse("$root/libraries/3"))
        assertNull(KavitaSearch.parse("kavita-search:?lib=3&page=1"))
        assertNull(KavitaSearch.parse("kavita-search:?q=%20&page=1"))
    }

    @Test fun pageAddressesWorkForThePlaces() {
        val first = KavitaSearch.url(KavitaSearch.Query(3, "개코"))
        val next = KavitaSearch.url(KavitaSearch.Query(3, "개코", 2))
        val urls = OpdsPageUrls.find(first, next)
        assertNotNull(urls)
        assertEquals(KavitaSearch.Query(3, "개코", 5), KavitaSearch.parse(urls!!.at(5)))
        // a number as the text, and no library, still tell the page
        val a = KavitaSearch.url(KavitaSearch.Query(null, "2"))
        assertEquals(KavitaSearch.Query(null, "2", 3), KavitaSearch.parse(OpdsPageUrls.find(a, KavitaSearch.url(KavitaSearch.Query(null, "2", 2)))!!.at(3)))
    }

    private fun series(id: Long?, name: String, lib: Int) = MetaSeries(libraryId = lib, seriesName = name, seriesId = id, coverUrl = "c$id", latestMtime = "2026-01-01T00:00:00Z")

    @Test fun feedMakesFoldersAndSaysTheLibraryOutside() {
        val page = MetaPage(items = listOf(series(11, "개코형사", 1), series(null, "번호없음", 1), series(12, "개코원숭이", 2)), hasMore = true, total = 40)
        val all = KavitaSearch.feed(KavitaSearch.Query(null, "개코"), page, mapOf(1 to "만화", 2 to "책"), "$root/", 50)
        assertEquals(listOf("개코형사", "개코원숭이"), all.entries.map { it.title })
        assertEquals(listOf("📁 만화", "📁 책"), all.entries.map { it.author })
        assertEquals("$root/series/11", all.entries[0].navHref)
        assertEquals(40, all.totalResults); assertEquals(50, all.itemsPerPage)
        assertEquals(KavitaSearch.Query(null, "개코", 2), KavitaSearch.parse(all.next!!))
        assertTrue(all.entries.none { it.isBook })
        // inside a library: no library line, and the last page has no next
        val inside = KavitaSearch.feed(KavitaSearch.Query(2, "개코"), page.copy(hasMore = false), mapOf(2 to "책"), root, 50)
        assertTrue(inside.entries.all { it.author == null })
        assertNull(inside.next)
    }

    private fun assertTrue(b: Boolean) = org.junit.Assert.assertTrue(b)

    @Test fun searchFieldTravelsInTheAddress() {
        val q = KavitaSearch.Query(3, "김영하", field = "writer")
        assertEquals(q, KavitaSearch.parse(KavitaSearch.url(q)))
        // the title is the plain search: no extra part, and an address without one reads as the title
        val title = KavitaSearch.Query(null, "a", field = "title")
        assert(!KavitaSearch.url(title).contains("by="))
        assertNull(KavitaSearch.parse(KavitaSearch.url(title))?.field)
        assertEquals("genre", KavitaSearch.parse(KavitaSearch.url(KavitaSearch.Query(null, "x", 2, "genre")))?.field)
    }
}
