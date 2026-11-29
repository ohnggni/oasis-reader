package com.oasisreader.app

import com.oasisreader.app.data.BookMeta
import com.oasisreader.app.data.Sidecar
import com.oasisreader.app.data.Sidecars
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.text.Normalizer

class BookMetaTest {
    private val welaaa = """{
        "schema_version": 1, "source": "WelaaaBooks Android", "content_id": 12345, "content_code": "E-1",
        "title": " 데미안 ", "author": "헤르만 헤세", "content_type": "ebook", "format": "epub",
        "cover_url": "https://example.com/c.jpg", "summary": "…", "description": "…", "publisher": "출판사",
        "isbn": "9791100000000", "series_name": "세계문학", "tags": ["a"], "categories": [{"id": 1}],
        "created_at": "2026-11-29T00:00:00Z", "file_name": "데미안.epub", "file_size": 1000, "new_key": {"x": null}
    }"""

    @Test fun readsTheExportAndIgnoresTheRest() {
        assertEquals(
            BookMeta("데미안", "헤르만 헤세", "9791100000000", "세계문학", "https://example.com/c.jpg", "데미안.epub"),
            BookMeta.parse(welaaa),
        )
        assertEquals("제목", BookMeta.parse("﻿{\"title\":\"제목\"}")?.title)
        assertEquals("가, 나", BookMeta.parse("""{"author":["가","","나"]}""")?.author)
    }

    @Test fun contentIdStandsInForAMissingIsbn() {
        assertEquals("12345", BookMeta.parse("""{"content_id": 12345}""")?.identifier)
        assertEquals("c-7", BookMeta.parse("""{"isbn": "", "content_id": "c-7"}""")?.identifier)
        assertEquals("c-7", BookMeta.parse("""{"isbn": null, "content_id": "c-7"}""")?.identifier)
        assertNull(BookMeta.parse("""{"title": "x"}""")?.identifier)
    }

    @Test fun blankOrWrongKindOfValueIsMissing() {
        val m = BookMeta.parse("""{"title": "  ", "author": null, "series_name": {"name": "x"}}""")!!
        assertNull(m.title)
        assertNull(m.author)
        assertNull(m.series)
    }

    @Test fun brokenJsonSaysNothing() {
        assertNull(BookMeta.parse("""{"title": "끊긴"""))
        assertNull(BookMeta.parse(""))
        assertNull(BookMeta.parse("[1, 2]"))
        assertNull(BookMeta.parse("not json at all"))
    }

    private val never: (String) -> String? = { error("must not be read: $it") }

    @Test fun sameNameFilesGoWithTheirBook() {
        val files = listOf("책.epub", "책.json", "책.jpg", "둘째.cbz", "둘째.PNG", "셋째.pdf", "metadata.json")
        val got = Sidecars.match(listOf("책.epub"), files, never)
        assertEquals(mapOf("책.epub" to Sidecar("책.json", "책.jpg")), got)
        assertEquals(Sidecar(null, "둘째.PNG"), Sidecars.match(listOf("둘째.cbz"), files) { null }["둘째.cbz"])
        assertEquals(emptyMap<String, Sidecar>(), Sidecars.match(listOf("셋째.pdf"), files) { null })
    }

    @Test fun jpgComesBeforeJpegAndPng() {
        val files = listOf("a.png", "a.jpeg", "a.jpg")
        assertEquals("a.jpg", Sidecars.match(listOf("a.epub"), files) { null }["a.epub"]?.image)
        assertEquals("a.jpeg", Sidecars.match(listOf("a.epub"), files.dropLast(1)) { null }["a.epub"]?.image)
    }

    @Test fun anExactNameBeatsOneThatDiffersInCase() {
        val files = listOf("A.JSON", "a.json")
        assertEquals("a.json", Sidecars.match(listOf("a.epub"), files, never)["a.epub"]?.json)
        assertEquals("A.JSON", Sidecars.match(listOf("a.epub"), listOf("A.JSON"), never)["a.epub"]?.json)
    }

    @Test fun fileNameInsidePairsABookWithNoJsonOfItsName() {
        val inside = mapOf("100.json" to "다른.epub", "200.json" to "책.epub", "broken.json" to null)
        val asked = ArrayList<String>()
        val files = inside.keys.toList() + "있음.json"
        val got = Sidecars.match(listOf("책.epub", "있음.epub", "없음.epub"), files) { asked += it; inside[it] }
        assertEquals(Sidecar("200.json", null), got["책.epub"])
        assertEquals(Sidecar("있음.json", null), got["있음.epub"])
        assertNull(got["없음.epub"])
        // each other json once, never the one a book took by its name
        assertEquals(listOf("100.json", "200.json", "broken.json"), asked)
    }

    @Test fun anotherBooksOwnJsonIsNotOpened() {
        // one book of the folder is asked about (다음 권, a single download)
        val files = listOf("1.epub", "1.json", "1.jpg", "2.cbz", "2.json", "3.epub", "x.json")
        val asked = ArrayList<String>()
        val got = Sidecars.match(listOf("3.epub"), files) { asked += it; "3.epub" }
        assertEquals(Sidecar("x.json", null), got["3.epub"])
        assertEquals(listOf("x.json"), asked)
    }

    @Test fun decomposedHangulStillPairs() {
        val nfd = Normalizer.normalize("책.epub", Normalizer.Form.NFD)
        assertEquals("1.json", Sidecars.match(listOf(nfd), listOf("1.json")) { "책.epub" }[nfd]?.json)
    }

    @Test fun anythingBesideNeedsAJsonOrAPicture() {
        assertEquals(false, Sidecars.any(listOf("a.epub", "b.cbz", "memo.txt")))
        assertEquals(true, Sidecars.any(listOf("a.epub", "a.JPG")))
        assertEquals(true, Sidecars.any(listOf("x.json")))
    }

    @Test fun readingStopsAtTheLimit() {
        assertArrayEquals(byteArrayOf(1, 2, 3), Sidecars.readAtMost(byteArrayOf(1, 2, 3).inputStream(), 3))
        assertNull(Sidecars.readAtMost(byteArrayOf(1, 2, 3).inputStream(), 2))
    }
}
