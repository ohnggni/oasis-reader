package com.oasisreader.app

import com.oasisreader.app.data.Http
import com.oasisreader.app.data.KavitaCollection
import com.oasisreader.app.data.KavitaDecoded
import com.oasisreader.app.data.KavitaMapping
import com.oasisreader.app.data.KavitaSmartFilter
import com.oasisreader.app.data.KavitaPerson
import com.oasisreader.app.data.KavitaSeries
import com.oasisreader.app.data.KavitaSeriesMetadata
import com.oasisreader.app.data.KavitaStatement
import com.oasisreader.app.data.KavitaTag
import com.oasisreader.app.data.MetaName
import com.oasisreader.app.data.MetaPick
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 131: Kavita's saved filters and collections as the 📁 chip's choices, and the request they make. */
class KavitaPicksTest {
    private fun decoded(json: String) = KavitaMapping.decoded(Http.json.decodeFromString(KavitaDecoded.serializer(), json))

    private val andFilter = decoded(
        """{"id":3,"name":"읽는 중","statements":[{"comparison":0,"field":7,"value":"4"},{"comparison":5,"field":19,"value":"2"}],
            "combination":1,"sortOptions":{"sortField":4,"isAscending":false},"limitTo":0}""",
    )
    private val orFilter = decoded(
        """{"id":3,"name":"x","statements":[{"comparison":5,"field":19,"value":"2"}],"combination":0,
            "sortOptions":{"sortField":2,"isAscending":true},"limitTo":10}""",
    )

    @Test fun smartFiltersKeepSeriesOnly() {
        val l = Http.json.decodeFromString(
            ListSerializer(KavitaSmartFilter.serializer()),
            """[{"id":1,"name":"a","filter":"x","entityType":0},{"id":2,"name":"b","filter":"y","entityType":1},
               {"id":3,"name":"옛","filter":"z"},{"id":4,"name":"빈","filter":""}]""",
        )
        assertEquals(listOf(1 to "a", 3 to "옛"), KavitaMapping.smartFilters(l).map { it.id to it.name })
    }

    @Test fun decodedAnswer() {
        assertEquals(1, andFilter.combination)
        assertEquals(2, andFilter.statements.size)
        assertEquals(4 to false, andFilter.sortOptions.sortField to andFilter.sortOptions.isAscending)
        assertEquals(10, orFilter.limitTo)
        // missing parts: no statements, sorted by name
        val bare = decoded("""{"id":1}""")
        assertTrue(bare.statements.isEmpty())
        assertEquals(1 to true, bare.sortOptions.sortField to bare.sortOptions.isAscending)
    }

    @Test fun collections() {
        val l = Http.json.decodeFromString(
            ListSerializer(KavitaCollection.serializer()),
            """[{"id":5,"title":"모음","itemCount":3},{"id":6,"title":"빈","itemCount":0},{"id":7,"title":null}]""",
        )
        assertEquals(listOf(5 to "모음", 7 to "#7"), KavitaMapping.collections(l).map { it.id to it.name })
    }

    @Test fun pickParam() {
        val p = MetaPick(MetaPick.Kind.FILTER, 12, "a:b")
        assertEquals("filter:12", p.param)
        assertEquals(p, MetaPick.parse(p.stored()))
        assertEquals(MetaPick(MetaPick.Kind.COLLECTION, 5, ""), MetaPick.parse("collection:5"))
        assertNull(MetaPick.parse("1,4")); assertNull(MetaPick.parse(null)); assertNull(MetaPick.parse("filter:x"))
    }

    @Test fun collectionCondition() {
        val f = KavitaMapping.filter("collection:5", null, "name")
        assertEquals(listOf(Triple(0, 7, "5")), f.statements.map { Triple(it.comparison, it.field, it.value) })
        val withName = KavitaMapping.filter("collection:5", "괴력", "name").statements
        assertEquals(listOf(0 to 7, 7 to 1), withName.map { it.comparison to it.field })
    }

    @Test fun smartFilterIsUsedAsItIsWithItsOwnSortFirst() {
        val f = KavitaMapping.filter("filter:3", null, KavitaMapping.SORT_OF_FILTER, andFilter)
        assertEquals(andFilter, f)
        val chip = KavitaMapping.filter("filter:3", null, "name", andFilter)
        assertEquals(andFilter.statements, chip.statements)
        assertEquals(1 to true, chip.sortOptions.sortField to chip.sortOptions.isAscending)
    }

    @Test fun searchInsideAnAndFilter() {
        val f = KavitaMapping.filter("filter:3", " 괴력 ", KavitaMapping.SORT_OF_FILTER, andFilter)
        assertEquals(andFilter.statements + com.oasisreader.app.data.KavitaStatement(7, 1, "괴력"), f.statements)
        assertEquals(1, f.combination)
        assertFalse(KavitaMapping.widensSearch("filter:3", "괴력", andFilter))
    }

    @Test fun searchWidensAnOrFilter() {
        assertTrue(KavitaMapping.widensSearch("filter:3", "괴력", orFilter))
        assertFalse(KavitaMapping.widensSearch("filter:3", " ", orFilter))
        assertFalse(KavitaMapping.widensSearch("2", "괴력", orFilter))
        val f = KavitaMapping.filter("filter:3", "괴력", KavitaMapping.SORT_OF_FILTER, orFilter)
        assertEquals(listOf(7 to 1), f.statements.map { it.comparison to it.field })
        assertEquals(1, f.combination)
        // without a search the Or filter is used whole
        assertEquals(orFilter, KavitaMapping.filter("filter:3", null, KavitaMapping.SORT_OF_FILTER, orFilter))
    }

    @Test fun libraryRequestsStayAsTheyWere() {
        val f = KavitaMapping.filter("1,4", null, "name")
        assertEquals(listOf(Triple(5, 19, "1,4")), f.statements.map { Triple(it.comparison, it.field, it.value) })
    }

    // ── 133: the 🔖 list laid over the libraries ───────────────────

    private fun stmts(f: com.oasisreader.app.data.KavitaFilter) = f.statements.map { Triple(it.comparison, it.field, it.value) }

    @Test fun scopeCarriesTheChoiceAndTheLibraries() {
        val p = MetaPick(MetaPick.Kind.WANT, 0, "Want to Read")
        assertEquals("want:0|1,4", MetaPick.scope(p, "1,4"))
        assertEquals("want:0|", MetaPick.scope(p, null))
        assertEquals("1,4", MetaPick.scope(null, "1,4"))
        assertEquals(p.copy(name = ""), MetaPick.parse("want:0|1,4"))
        assertEquals("1,4", MetaPick.libsOf("want:0|1,4")); assertNull(MetaPick.libsOf("want:0|"))
        assertEquals("1,4", MetaPick.libsOf("1,4")); assertNull(MetaPick.libsOf("filter:3")); assertNull(MetaPick.libsOf(null))
    }

    @Test fun listsLaidOverLibraries() {
        // want to read and a collection: their own condition, then the libraries
        assertEquals(listOf(Triple(5, 19, "1,4")), stmts(KavitaMapping.filter("want:0|1,4", null, "name")))
        assertEquals(listOf(Triple(0, 7, "5"), Triple(5, 19, "1,4")), stmts(KavitaMapping.filter("collection:5|1,4", null, "name")))
        assertTrue(KavitaMapping.filter("want:0|", null, "name").statements.isEmpty())
    }

    @Test fun andFilterGetsTheLibrariesOrLetsThemGo() {
        val and = stmts(KavitaMapping.filter("filter:3|2", null, KavitaMapping.SORT_OF_FILTER, andFilter))
        assertEquals(stmts(andFilter) + Triple(5, 19, "2"), and)
        val or = KavitaMapping.filter("filter:3|2", null, KavitaMapping.SORT_OF_FILTER, orFilter)
        assertEquals(orFilter, or)
        assertTrue(KavitaMapping.letsGoLibraries("filter:3|2", null, orFilter))
        assertFalse(KavitaMapping.letsGoLibraries("filter:3|", null, orFilter))
        assertFalse(KavitaMapping.letsGoLibraries("filter:3|2", null, andFilter))
        assertFalse(KavitaMapping.letsGoLibraries("filter:3|2", "x", orFilter))
    }

    @Test fun searchOnTopOfTheList() {
        val f = KavitaMapping.filter("collection:5|1", "괴력", "name")
        assertEquals(listOf(Triple(0, 7, "5"), Triple(5, 19, "1"), Triple(7, 1, "괴력")), stmts(f))
        // an Or filter with a search: the filter is let go, the libraries stay
        val w = KavitaMapping.filter("filter:3|2", "괴력", KavitaMapping.SORT_OF_FILTER, orFilter)
        assertEquals(listOf(Triple(5, 19, "2"), Triple(7, 1, "괴력")), stmts(w))
        // 이어 보기 takes no conditions: a search leaves it
        assertTrue(KavitaMapping.widensSearch("ondeck:0|", "괴력", null))
        assertFalse(KavitaMapping.widensSearch("ondeck:0|", " ", null))
    }

    @Test fun onDeckAsksOneLibraryOrKeepsSome() {
        assertEquals(0, KavitaMapping.onDeckLibrary("ondeck:0|"))
        assertEquals(3, KavitaMapping.onDeckLibrary("ondeck:0|3"))
        assertEquals(0, KavitaMapping.onDeckLibrary("ondeck:0|3,5"))
        val items = listOf(KavitaSeries(1, libraryId = 3), KavitaSeries(2, libraryId = 4), KavitaSeries(3, libraryId = 5))
        assertEquals(listOf(1L, 3L), KavitaMapping.onDeckKeep("ondeck:0|3,5", items).map { it.id })
        assertEquals(3, KavitaMapping.onDeckKeep("ondeck:0|3", items).size)
    }

    // ── 134: a series' card, the shared names, the search fields ───────

    @Test fun peopleAndTagsAsLists() {
        val w = MetaPick(MetaPick.Kind.WRITER, 7, "작가")
        assertEquals(listOf(Triple(5, 17, "7")), stmts(KavitaMapping.filter(w.param + "|", null, "name")))
        assertEquals(listOf(Triple(5, 18, "9"), Triple(5, 19, "1,2")), stmts(KavitaMapping.filter("genre:9|1,2", null, "name")))
        assertEquals(listOf(Triple(5, 10, "4")), stmts(KavitaMapping.filter("publisher:4|", null, "name")))
        assertEquals(listOf(Triple(5, 6, "8")), stmts(KavitaMapping.filter("tag:8|", null, "name")))
        assertTrue(w.kind.temporary); assertFalse(MetaPick.Kind.WANT.temporary)
    }

    @Test fun namesToNumbers() {
        val names = listOf(MetaName(1, "Fantasy"), MetaName(2, "Dark Fantasy"), MetaName(3, "로맨스"), MetaName(1, "Fantasy"))
        assertEquals(listOf(1, 2), KavitaMapping.matchIds(names, " fantasy "))
        assertEquals(listOf(3), KavitaMapping.matchIds(names, "로맨"))
        assertTrue(KavitaMapping.matchIds(names, "없음").isEmpty())
        assertTrue(KavitaMapping.matchIds(names, "  ").isEmpty())
    }

    @Test fun searchFields() {
        assertEquals(KavitaStatement(7, 1, "a"), KavitaMapping.searchStatement(null, " a ", emptyList()))
        assertEquals(KavitaStatement(7, 1, "a"), KavitaMapping.searchStatement("title", "a", emptyList()))
        assertEquals(KavitaStatement(7, 0, "줄거리"), KavitaMapping.searchStatement("summary", "줄거리", emptyList()))
        assertEquals(KavitaStatement(5, 18, "1,2"), KavitaMapping.searchStatement("genre", "x", listOf(1, 2)))
        assertEquals(KavitaStatement(5, 6, "3"), KavitaMapping.searchStatement("tag", "x", listOf(3)))
        assertEquals(KavitaStatement(5, 17, "4"), KavitaMapping.searchStatement("writer", "x", listOf(4)))
        assertNull(KavitaMapping.searchStatement("genre", "x", emptyList()))   // no such name: nothing matches
        assertNull(KavitaMapping.searchStatement("writer", " ", listOf(4)))
        assertTrue(KavitaMapping.noMatch("genre").contains("장르"))
    }

    @Test fun searchStatementIsAddedToTheList() {
        val st = KavitaMapping.searchStatement("writer", "x", listOf(4))
        val f = KavitaMapping.filter("collection:5|1", "x", "name", null, st)
        assertEquals(listOf(Triple(0, 7, "5"), Triple(5, 19, "1"), Triple(5, 17, "4")), stmts(f))
    }

    @Test fun seriesCardInfo() {
        val m = Http.json.decodeFromString(
            KavitaSeriesMetadata.serializer(),
            """{"summary":" 줄거리 ","genres":[{"id":2,"title":"판타지"},{"id":3,"title":" "}],"tags":[{"id":5,"title":"학원"}],
               "writers":[{"id":7,"name":"작가A"},{"id":7,"name":"작가A"}],"publishers":[{"id":9,"name":"출판B"}],
               "releaseYear":2020,"publicationStatus":2}""",
        )
        val i = KavitaMapping.info(m)
        assertEquals("줄거리", i.summary)
        assertEquals(listOf(MetaName(2, "판타지")), i.genres)
        assertEquals(listOf(MetaName(5, "학원")), i.tags)
        assertEquals(listOf(MetaName(7, "작가A")), i.writers)
        assertEquals(listOf(MetaName(9, "출판B")), i.publishers)
        assertEquals(2020, i.year); assertEquals("완결", i.status)
        // nothing said: nothing to show
        val e = KavitaMapping.info(KavitaSeriesMetadata())
        assertNull(e.summary); assertNull(e.year); assertNull(e.status); assertTrue(e.writers.isEmpty())
    }

    @Test fun summaryHtmlAsText() {
        assertEquals("첫 줄\n둘째 & 셋째", KavitaMapping.plain("<p>첫 줄</p><p>둘째 &amp; 셋째</p>"))
        assertEquals("a\nb", KavitaMapping.plain("a<br />b"))
        assertEquals("그냥 글", KavitaMapping.plain(" 그냥 글 "))
    }

    @Test fun `sort of the chip is always used except filter order with a saved filter`() {
        val f = KavitaMapping.SORT_OF_FILTER
        assertEquals("name", KavitaMapping.sortFor(MetaPick.Kind.FILTER, false, "name"))
        assertEquals(f, KavitaMapping.sortFor(MetaPick.Kind.FILTER, true, "name"))
        assertEquals("name", KavitaMapping.sortFor(MetaPick.Kind.WANT, true, "name"))
        assertEquals("name", KavitaMapping.sortFor(MetaPick.Kind.COLLECTION, true, "name"))
        assertEquals("name", KavitaMapping.sortFor(MetaPick.Kind.ONDECK, true, "name"))
        assertEquals("name", KavitaMapping.sortFor(null, true, "name"))
    }

    @Test fun personNameFilterAsksForNamesThatContainTheText() {
        val f = com.oasisreader.app.data.KavitaMapping.personNameFilter("  김영하 ")
        assertEquals(listOf(com.oasisreader.app.data.KavitaStatement(7, 2, "김영하")), f.statements)
        assertEquals(1, f.combination)
        assertEquals(com.oasisreader.app.data.KavitaSort(1, true), f.sortOptions)
    }
}
