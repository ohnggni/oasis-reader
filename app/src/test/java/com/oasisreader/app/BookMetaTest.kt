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

    private fun one(book: String, files: List<String>, text: Map<String, String> = emptyMap()) =
        Sidecars.match(listOf(book), files) { text[it] }[book]

    @Test fun sameNameFilesGoWithTheirBook() {
        val files = listOf("책.epub", "책.json", "책.jpg", "둘째.cbz", "둘째.PNG", "셋째.pdf", "metadata.json")
        val got = Sidecars.match(listOf("책.epub"), files, never)
        assertEquals(mapOf("책.epub" to Sidecar("책.json", "책.jpg")), got)
        assertEquals(Sidecar(null, "둘째.PNG"), one("둘째.cbz", files))
        assertNull(one("셋째.pdf", files))
    }

    @Test fun jpgComesBeforeJpegAndPng() {
        val files = listOf("a.epub", "a.png", "a.jpeg", "a.jpg")
        assertEquals("a.jpg", one("a.epub", files)?.image)
        assertEquals("a.jpeg", one("a.epub", files.dropLast(1))?.image)
    }

    @Test fun anExactNameBeatsOneThatDiffersInCase() {
        val files = listOf("a.epub", "A.JSON", "a.json")
        assertEquals("a.json", Sidecars.match(listOf("a.epub"), files, never)["a.epub"]?.json)
        assertEquals("A.JSON", Sidecars.match(listOf("a.epub"), listOf("a.epub", "A.JSON"), never)["a.epub"]?.json)
    }

    @Test fun ownNameThenMetadataThenMeta() {
        val any = """{"title": "x"}"""
        val text = mapOf("metadata.json" to any, "meta.json" to any)
        val all = listOf("책.epub", "meta.json", "metadata.json", "책.json")
        assertEquals("책.json", one("책.epub", all, text)?.json)
        assertEquals("metadata.json", one("책.epub", all - "책.json", text)?.json)
        assertEquals("meta.json", one("책.epub", listOf("책.epub", "meta.json"), text)?.json)
        assertEquals("Metadata.JSON", one("책.epub", listOf("책.epub", "Metadata.JSON"), mapOf("Metadata.JSON" to any))?.json)
    }

    @Test fun inAFolderOfSeveralBooksTheSharedJsonMustNameTheBook() {
        val files = listOf("1.epub", "2.cbz", "3.pdf", "metadata.json", "meta.json", "cover.jpg")
        val text = mapOf("metadata.json" to """{"file_name": "2.cbz"}""", "meta.json" to """{"file_name": "경로/3.pdf"}""")
        val asked = ArrayList<String>()
        val got = Sidecars.match(listOf("1.epub", "2.cbz", "3.pdf"), files) { asked += it; text[it] }
        assertEquals(mapOf("2.cbz" to Sidecar("metadata.json", null), "3.pdf" to Sidecar("meta.json", null)), got)
        assertEquals(listOf("metadata.json", "meta.json"), asked)   // once each
        // no file_name: nobody's, when there are several
        assertNull(one("1.epub", files, mapOf("metadata.json" to """{"title": "x"}""")))
    }

    @Test fun oneBookOfAFolderCountsEvenWhenAskedAlone() {
        // 다음 권, a single download: the folder, not the question, says how many books there are
        val files = listOf("1.epub", "2.epub", "metadata.json")
        assertNull(one("2.epub", files, mapOf("metadata.json" to """{"title": "x"}""")))
    }

    @Test fun theOnlyBookOfAFolderNeedsNoFileName() {
        val files = listOf("책.epub", "metadata.json", "memo.nfo")
        assertEquals("metadata.json", one("책.epub", files, mapOf("metadata.json" to """{"title": "x"}"""))?.json)
        assertEquals("metadata.json", one("책.epub", files, mapOf("metadata.json" to """{"file_name": "책.epub"}"""))?.json)
        // naming another file: not this book's
        assertNull(one("책.epub", files, mapOf("metadata.json" to """{"file_name": "다른.epub"}""")))
    }

    @Test fun whatMetadataCannotGiveMetaMay() {
        val files = listOf("책.epub", "metadata.json", "meta.json")
        val good = """{"title": "x"}"""
        for (bad in listOf("""{"file_name": "다른.epub"}""", """{"schema": "shyni.audiobook"}""", "{broken")) {
            assertEquals(bad, "meta.json", one("책.epub", files, mapOf("metadata.json" to bad, "meta.json" to good))?.json)
        }
        assertNull(one("책.epub", files))   // neither can be read
    }

    @Test fun audiobookJsonIsPassedOver() {
        val files = listOf("책.epub", "metadata.json", "cover.jpg")
        for (kind in listOf(
            """"schema": "shyni.audiobook"""", """"type": "AudioBook"""", """"format": "audio_book"""",
            """"content_type": "audio"""", """"content_type": "audiobook", "file_name": "책.epub"""",
        )) {
            assertEquals(kind, true, BookMeta.parse("{$kind}")?.audio)
            assertNull(kind, one("책.epub", files, mapOf("metadata.json" to """{"title": "x", $kind}""")))
        }
        val ebook = """{"schema_version": 1, "type": "ebook", "format": "epub", "content_type": "ebook", "title": "audiobook"}"""
        assertEquals(false, BookMeta.parse(ebook)?.audio)
        assertEquals(false, BookMeta.parse(welaaa)?.audio)
    }

    @Test fun coverFileOnlyForTheOnlyBookPairedThroughASharedName() {
        val json = mapOf("metadata.json" to """{"file_name": "책.epub"}""", "meta.json" to "{}")
        val base = listOf("책.epub", "metadata.json", "cover.png", "cover.jpeg")
        assertEquals("cover.jpeg", one("책.epub", base, json)?.image)
        assertEquals("cover.jpg", one("책.epub", base + "cover.jpg", json)?.image)
        assertEquals("Cover.JPG", one("책.epub", listOf("책.epub", "meta.json", "Cover.JPG"), json)?.image)
        // the book's own picture comes first
        assertEquals("책.png", one("책.epub", base + "책.png", json)?.image)
        // several books · its own json · no json at all: cover.jpg is nobody's
        assertNull(one("책.epub", base + "둘.epub", json)?.image)
        assertNull(one("책.epub", base + "책.json", json)?.image)
        assertNull(one("책.epub", listOf("책.epub", "cover.jpg")))
    }

    @Test fun anyOtherJsonIsNoLongerPaired() {
        val files = listOf("책.epub", "100.json", "info.json")
        assertEquals(emptyMap<String, Sidecar>(), Sidecars.match(listOf("책.epub"), files, never))
    }

    @Test fun aBookCalledMetadataKeepsItsJson() {
        val files = listOf("metadata.epub", "other.epub", "metadata.json")
        val got = Sidecars.match(listOf("metadata.epub", "other.epub"), files) { """{"file_name": "other.epub"}""" }
        assertEquals(mapOf("metadata.epub" to Sidecar("metadata.json", null)), got)
    }

    @Test fun decomposedHangulStillPairs() {
        val nfd = Normalizer.normalize("책.epub", Normalizer.Form.NFD)
        val files = listOf(nfd, "다른.epub", "metadata.json")
        assertEquals("metadata.json", one(nfd, files, mapOf("metadata.json" to """{"file_name": "책.epub"}"""))?.json)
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
