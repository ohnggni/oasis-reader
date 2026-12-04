package com.oasisreader.app

import com.oasisreader.app.data.Http
import com.oasisreader.app.data.KavitaCollection
import com.oasisreader.app.data.KavitaDecoded
import com.oasisreader.app.data.KavitaMapping
import com.oasisreader.app.data.KavitaSmartFilter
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
}
