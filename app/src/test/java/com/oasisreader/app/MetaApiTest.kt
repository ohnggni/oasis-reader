package com.oasisreader.app

import com.oasisreader.app.data.BookAbout
import com.oasisreader.app.data.BookMeta
import com.oasisreader.app.data.Http
import com.oasisreader.app.data.MetaApi
import com.oasisreader.app.data.MetaBook
import com.oasisreader.app.data.MetaPage
import com.oasisreader.app.data.MetaSeries
import com.oasisreader.app.data.Server
import com.oasisreader.app.meta.OasisMetaSource
import com.oasisreader.app.data.OpdsClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Responses copied from oasis-meta-api.md. */
class MetaApiTest {

    @Test fun seriesPage() {
        val json = """
        {
          "items": [
            {
              "library_id": 23,
              "series_name": "초세기담 메이즈폭열시공",
              "book_count": 6,
              "latest_mtime": "2026-09-21T05:13:56Z",
              "first_mtime": "2026-09-21T05:13:46Z",
              "latest_added": "2026-10-03 04:31:36",
              "first_book_id": 267582
            }
          ],
          "page": 1, "limit": 3, "has_more": true
        }"""
        val p = Http.json.decodeFromString(MetaPage.serializer(MetaSeries.serializer()), json)
        assertEquals(1, p.items.size)
        assertEquals("초세기담 메이즈폭열시공", p.items[0].seriesName)
        assertEquals(267582L, p.items[0].firstBookId)
        assertTrue(p.hasMore)
    }

    @Test fun book() {
        val json = """
        {
          "id": 152398,
          "title": "3",
          "display_title": "앤틱 로맨틱 03권 (완결)",
          "series_name": "앤틱 로맨틱 [하즈키 카오루]",
          "author": "이영빈",
          "library_id": 23,
          "file_name": "앤틱 로맨틱 03권 (완결)#190.cbz",
          "file_format": "cbz",
          "file_size": 62433496,
          "total_pages": 190,
          "file_mtime": "2022-05-20T01:45:54Z",
          "created_at": "2026-06-30 05:25:03",
          "download_path": "/opds/download/general/152398"
        }"""
        val b = Http.json.decodeFromString(MetaBook.serializer(), json)
        assertEquals("앤틱 로맨틱 03권 (완결)", b.name)
        assertTrue(b.isComic)
        assertTrue(b.readable)
        assertEquals("general" to 152398L, MetaApi.idFromDownload("https://book.example.com" + b.downloadPath))
    }

    @Test fun genericTitles() {
        assertTrue(OpdsClient.isGenericTitle("[만화] 1"))
        assertTrue(OpdsClient.isGenericTitle("3권"))
        assertFalse(OpdsClient.isGenericTitle("앤틱 로맨틱 03권"))
        assertEquals("1", OpdsClient.numberIn("[만화] 1"))
    }

    @Test fun contentDisposition() {
        val cd = "inline; filename=\"book_152396.cbz\"; filename*=UTF-8''%EC%95%A4%ED%8B%B1%20%EB%A1%9C%EB%A7%A8%ED%8B%B1%2001%EA%B6%8C%23188.cbz"
        assertEquals("앤틱 로맨틱 01권#188.cbz", OpdsClient.fileNameFrom(cd))
        assertEquals("a b.epub", OpdsClient.fileNameFrom("attachment; filename=\"a b.epub\""))
    }

    @Test fun seriesCoverField() {
        val json = """{"items":[{"library_id":23,"series_name":"x","book_count":1,"first_book_id":5,"cover_url":"/covers/2/book_ab.webp"}],"page":1,"limit":1,"has_more":false}"""
        val p = Http.json.decodeFromString(MetaPage.serializer(MetaSeries.serializer()), json)
        assertEquals("/covers/2/book_ab.webp", p.items[0].coverUrl)
    }

    @Test fun bookSummary() {
        val json = """{"id":2768,"display_title":"도시정벌 10부","summary":"달도 차면 기운다 했다.\n하지만...","summary_trust":"ok","latest_added":"x"}"""
        val b = Http.json.decodeFromString(MetaBook.serializer(), json)
        assertEquals("달도 차면 기운다 했다.\n하지만...", b.summary)
        assertEquals("ok", b.summaryTrust)
        val n = Http.json.decodeFromString(MetaBook.serializer(), """{"id":1,"summary":null,"summary_trust":null}""")
        assertEquals(null, n.summary)
    }

    private fun decode(json: String) = Http.json.decodeFromString(MetaBook.serializer(), json)

    @Test fun moreAboutABook() {
        val b = decode("""{"id":7,"display_title":"x","publisher":"갤리온","isbn":"9788901270203",
            "tags":["레몬심리"," ","처세술"],"categories":["자기계발","심리"],"content_id":14873,
            "description":"소개글","page_count":284,"published_date":"2023-11-01","badges":["완결"],
            "star_average":4.5,"enriched":true}""")
        assertEquals("14873", b.contentId)
        assertEquals(listOf("완결"), b.badges)
        assertEquals(
            BookAbout("갤리온", "2023-11-01", 284, "9788901270203", listOf("자기계발", "심리"), listOf("레몬심리", "처세술"), "소개글"),
            b.about,
        )
        assertEquals("e05-1", decode("""{"id":7,"content_id":"e05-1"}""").contentId)
    }

    @Test fun nothingMoreAboutABook() {
        // bookoasis' own shape, and the new fields sent empty
        for (json in listOf(
            """{"id":152398,"display_title":"앤틱 로맨틱 03권","series_name":"앤틱","file_format":"cbz","total_pages":190,"summary":"s","summary_trust":"ok"}""",
            """{"id":1,"publisher":"","isbn":null,"tags":[],"categories":null,"content_id":null,"description":" ","page_count":0,"published_date":null,"badges":null}""",
        )) {
            val b = decode(json)
            assertEquals(BookAbout(), b.about)
            assertEquals(null, b.contentId)
            assertTrue(b.badges.isNullOrEmpty())
        }
        // the printed book's pages are not the file's
        assertEquals(190, decode("""{"id":1,"file_format":"cbz","total_pages":190,"page_count":300}""").pageCount)
    }

    @Test fun originalTitle() {
        val b = decode("""{"id":1,"original_title":" Das Gewissheitsprinzip "}""")
        assertEquals("Das Gewissheitsprinzip", b.about.originalTitle)
        for (json in listOf("""{"id":1}""", """{"id":1,"original_title":null}""", """{"id":1,"original_title":" "}""")) {
            assertEquals(json, null, decode(json).about.originalTitle)
        }
        assertEquals("Emma", BookMeta.about("""{"original_title":"Emma"}""")?.originalTitle)
    }

    @Test fun summaryWithoutTheDescription() {
        val cut = BookAbout.Companion::summaryWithout
        assertEquals("한 줄 요약", cut("한 줄 요약\n\n책 소개 첫 줄\n둘째 줄", "책 소개 첫 줄 둘째  줄"))
        assertEquals("앞\n\n뒤", cut("앞\n\n가운데\r\n소개\n\n\n뒤", " 가운데 소개\n"))
        assertEquals("뒤", cut("소개\u00a0글\n\n뒤", "소개 글"))
        assertEquals(null, cut("소개 글\n", "소개 글"))
        assertEquals("다른 줄거리", cut(" 다른 줄거리 ", "소개 글"))
        assertEquals("줄거리", cut("줄거리", null))
        assertEquals("줄거리", cut("줄거리", "  "))
        assertEquals(null, cut(null, "소개 글"))
        assertEquals(null, cut("  ", null))
    }

    @Test fun aboutFromTheFileBesideTheBook() {
        val a = BookMeta.about(
            """{"content_id":"14873","publisher":"갤리온","isbn":"","tags":["가","나"],"categories":["자기계발",{"id":2,"name":"심리"},{"id":3}],
                "description":"첫 줄\n둘째 줄","page_count":100}""",
        )!!
        // isbn only (content_id is no ISBN); no date or page count from this file
        assertEquals(BookAbout("갤리온", null, null, null, listOf("자기계발", "심리"), listOf("가", "나"), "첫 줄\n둘째 줄"), a)
        assertEquals(BookAbout(), BookMeta.about("{}"))
        assertEquals(null, BookMeta.about("{broken"))
    }

    @Test fun junkTitles() {
        listOf("unknown title", "Unknown", "Untitled", "", "제목 없음").forEach { assertTrue(it, OpdsClient.isPoorTitle(it)) }
        listOf("월간 샘터 2026년 1월호", "Unknown Pleasures", "Book of Days").forEach { assertFalse(it, OpdsClient.isPoorTitle(it)) }
    }

    /** The source the screens ask answers as oasis-meta did: the same keys and download addresses. */
    @Test fun asASource() {
        val server = Server("s1", "n", "https://book.example.com/opds", "u", "p", "https://meta.example.com", "adult")
        val source = OasisMetaSource(MetaApi(server))
        val b = decode("""{"id":7,"download_path":"/opds/download/adult/7"}""")
        assertEquals("meta:adult:7", source.key(b))
        assertEquals("https://book.example.com/opds/download/adult/7", source.downloadUrl(b))
        assertEquals(null, source.downloadUrl(decode("""{"id":8}""")))
        assertEquals(server, source.server)
    }
}
