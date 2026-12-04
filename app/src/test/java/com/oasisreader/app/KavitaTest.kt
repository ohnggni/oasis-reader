package com.oasisreader.app

import com.oasisreader.app.data.Acquisition
import com.oasisreader.app.data.BookOrigin
import com.oasisreader.app.data.Http
import com.oasisreader.app.data.Kavita
import com.oasisreader.app.data.KavitaApi
import com.oasisreader.app.data.KavitaFile
import com.oasisreader.app.data.KavitaFilter
import com.oasisreader.app.data.KavitaLibrary
import com.oasisreader.app.data.KavitaMapping
import com.oasisreader.app.data.KavitaSeries
import com.oasisreader.app.data.KavitaSeriesMetadata
import com.oasisreader.app.data.KavitaVolume
import com.oasisreader.app.data.OpdsEntry
import com.oasisreader.app.data.OpdsFeed
import com.oasisreader.app.data.Server
import com.oasisreader.app.data.ServerSettings
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Responses in the shape of Kavita's API (main 7fcf108). */
class KavitaTest {
    private val base = "https://k.example.com/kavita"
    private val key = "0123456789abcdef0123456789abcdef"

    @Test fun address() {
        listOf(
            "$base", "$base/", " $base/api/opds/$key ", "$base/api/opds/$key/libraries/1?pageNumber=2", "$base/api",
            "$base/API/OPDS/$key",
        ).forEach { assertEquals(it, base, Kavita.baseAddress(it)) }
        assertEquals("http://192.168.0.5:5000", Kavita.baseAddress("http://192.168.0.5:5000/"))
        assertEquals(key, Kavita.keyIn("$base/api/opds/$key"))
        assertEquals(key, Kavita.keyIn("$base/api/image/series-cover?seriesId=1&apiKey=$key"))
        assertNull(Kavita.keyIn(base))
        assertNull(Kavita.keyIn(Kavita.opdsRoot(base)))
    }

    @Test fun keyIsHiddenAndPutBackOnlyForTheServer() {
        val real = "$base/api/opds/$key/libraries"
        val kept = Kavita.hide(real, key)
        assertFalse(kept.contains(key))
        assertEquals(kept, kept.toHttpUrl().toString())   // address parsing leaves the mark alone
        assertEquals(real, Kavita.reveal(kept, base, key))
        val other = "https://elsewhere.example.com/api/opds/${Kavita.KEY_MARK}"
        assertEquals(other, Kavita.reveal(other, base, key))
        assertEquals("x", Kavita.hide("x", ""))
    }

    @Test fun coverAddressesCarryTheMarkAndGetTheKeyOnlyAtRequest() {
        val c = KavitaMapping.seriesCover(base, 7)
        assertEquals("$base/api/Image/series-cover?seriesId=7&apiKey=${Kavita.KEY_MARK}", c)
        assertFalse(c.contains(key))
        assertEquals("$base/api/Image/series-cover?seriesId=7&apiKey=$key", Kavita.reveal(c, base, key))
        assertEquals("$base/api/Image/volume-cover?volumeId=2&apiKey=${Kavita.KEY_MARK}", KavitaMapping.volumeCover(base, 2))
        assertEquals("$base/api/Image/chapter-cover?chapterId=3&apiKey=${Kavita.KEY_MARK}", KavitaMapping.chapterCover(base, 3))
        assertEquals("$base/api/Image/library-cover?libraryId=4&apiKey=${Kavita.KEY_MARK}", KavitaMapping.libraryCover(base, 4))
        assertEquals("$base/api/Image/collection-cover?collectionTagId=5&apiKey=${Kavita.KEY_MARK}", KavitaMapping.collectionCover(base, 5))
        val other = "https://elsewhere.example.com/api/Image/series-cover?seriesId=7&apiKey=${Kavita.KEY_MARK}"
        assertEquals(other, Kavita.reveal(other, base, key))
    }

    @Test fun whoseAddress() {
        assertTrue(Kavita.owns(base, "$base/api/Download/chapter?chapterId=3"))
        assertTrue(Kavita.owns(base, "${Kavita.opdsRoot(base)}/series/1"))
        assertTrue(Kavita.owns("http://k.example.com/kavita", "$base/api/x"))        // moved to https
        assertFalse(Kavita.owns(base, "http://k.example.com/kavita/api/x"))          // never back to http
        assertFalse(Kavita.owns(base, "https://k.example.com/opds/download/general/1"))
        assertFalse(Kavita.owns(base, "https://k.example.com/api/Download/chapter?chapterId=3"))   // another path
        assertFalse(Kavita.owns(base, "https://other.example.com/kavita/api/x"))
        assertFalse(Kavita.sameSite(base.toHttpUrl(), "https://k.example.com:8443/".toHttpUrl()))
    }

    @Test fun chapterFromTheAddressReceived() {
        assertEquals(31L, Kavita.chapterFromDownload("$base/api/Download/chapter?chapterId=31"))
        assertEquals(
            31L,
            Kavita.chapterFromDownload("${Kavita.opdsRoot(base)}/series/2/volume/5/chapter/31/download/%EC%B1%85.cbz"),
        )
        assertNull(Kavita.chapterFromDownload("https://book.example.com/opds/download/general/152398"))
        assertNull(Kavita.chapterFromDownload("$base/api/Download/volume?volumeId=31"))
    }

    @Test fun opdsFeedAsKept() {
        val feed = OpdsFeed(
            "$base/api/opds/$key/series/2", "S", next = "$base/api/opds/$key/series/2?pageNumber=2",
            searchHref = "$base/api/opds/$key/search",
            entries = listOf(
                OpdsEntry(
                    "31", "1권", thumb = "$base/api/image/chapter-cover?chapterId=31&apiKey=$key",
                    acquisitions = listOf(Acquisition("$base/api/opds/$key/series/2/volume/5/chapter/31/download/a.cbz", "application/x-cbz")),
                ),
                OpdsEntry("2", "시리즈", navHref = "$base/api/opds/$key/series/2"),
            ),
        )
        val kept = Kavita.hide(feed, "s1", key)
        assertFalse(kept.toString().contains(key))
        assertEquals("kavita:s1:31", kept.entries[0].id)
        assertEquals("kavita:s1:opds:2", kept.entries[1].id)
        // the 시리즈 screens call the same book by the same name
        assertEquals(kept.entries[0].id, KavitaApi(server()).key(books().first { it.id == 31L }))
    }

    private fun server() = Server("s1", "n", base, "", key, "", Kavita.KIND)

    @Test fun serverEntry() {
        val k = server()
        assertTrue(k.isKavita && k.isComplete && k.hasMeta)
        assertEquals("$base/api/opds/${Kavita.KEY_MARK}", k.catalogUrl)
        assertFalse(k.copy(password = "").isComplete)
        val plain = Server("s2", "m", "https://k.example.com/opds", "u", "p")
        assertFalse(plain.isKavita || plain.hasMeta)
        assertEquals(plain.url, plain.catalogUrl)
        val all = listOf(plain, k)
        assertEquals("s1", ServerSettings.pick(all, "$base/api/Download/chapter?chapterId=1")?.id)
        assertEquals("s1", ServerSettings.pick(all, "${k.catalogUrl}/series/1/volume/2/chapter/3/download/a.cbz")?.id)
        assertEquals("s2", ServerSettings.pick(all, "https://k.example.com/opds/download/general/1")?.id)
        assertNull(ServerSettings.pick(listOf(k), "https://k.example.com/opds/download/general/1"))
    }

    @Test fun originKeepsTheSeriesNumber() {
        val o = BookOrigin.decode(BookOrigin.meta("s1", "S", 1, 2L))!!
        assertEquals(2L, o.seriesId)
        // as before for oasis-meta: nothing new is written
        assertFalse(BookOrigin.meta("s1", "S", 1)!!.contains("seriesId"))
    }

    @Test fun libraries() {
        val l = Http.json.decodeFromString(
            ListSerializer(KavitaLibrary.serializer()),
            """[{"id":1,"name":"만화","type":0,"coverImage":"x","folders":["/a"]},{"id":2,"name":null,"type":2}]""",
        ).map(KavitaMapping::library)
        assertEquals(listOf("만화", "#2"), l.map { it.name })
    }

    @Test fun seriesPage() {
        val items = Http.json.decodeFromString(
            ListSerializer(KavitaSeries.serializer()),
            """[{"id":2,"name":"괴력난신","originalName":"x","localizedName":"","sortName":"괴력난신","pages":10,"wordCount":0,
                "created":"2026-01-02T03:04:05.1234567","lastChapterAdded":"2026-11-01T20:00:00.5","lastChapterAddedUtc":"2026-11-01T11:00:00.5",
                "libraryId":1,"libraryName":"만화","format":1,"avgHoursToRead":1.5,"hasCoverImage":true,"folderPath":null},
              {"id":3,"name":"b","libraryId":1,"created":"0001-01-01T00:00:00","lastChapterAdded":null,"hasCoverImage":false}]""",
        )
        val p = KavitaMapping.page(base, items, """{"currentPage":1,"itemsPerPage":50,"totalItems":120,"totalPages":3}""", 1, 50)
        assertTrue(p.hasMore)
        assertEquals(120, p.total)
        val s = p.items[0]
        assertEquals(2L, s.seriesId)
        assertEquals("2026-11-01T11:00:00.500Z", s.latestMtime)
        assertEquals("$base/api/Image/series-cover?seriesId=2&apiKey=${Kavita.KEY_MARK}", s.coverUrl)
        assertTrue(s.bookCount < 0)
        assertEquals("$base/api/Image/series-cover?seriesId=3&apiKey=${Kavita.KEY_MARK}", p.items[1].coverUrl)   // asked even when said to have none
        assertNull(p.items[1].firstMtime)
        assertNull(p.items[1].latestMtime)
        assertFalse(KavitaMapping.page(base, items, """{"currentPage":3,"itemsPerPage":50,"totalItems":120,"totalPages":3}""", 3, 50).hasMore)
        // no header: a full page may have more behind it
        assertTrue(KavitaMapping.page(base, items, null, 1, 2).hasMore)
        assertFalse(KavitaMapping.page(base, items, "not json", 1, 50).hasMore)
    }

    /** The release (v0.9.1.4) sends the cover's file name and no hasCoverImage. */
    @Test fun releaseSeriesCovers() {
        val items = Http.json.decodeFromString(
            ListSerializer(KavitaSeries.serializer()),
            """[{"id":2,"name":"a","libraryId":1,"coverImage":"v1_s2.png","primaryColor":"#101010","secondaryColor":null},
              {"id":3,"name":"b","libraryId":1,"coverImage":""},
              {"id":4,"name":"c","libraryId":1,"coverImage":null},
              {"id":5,"name":"d","libraryId":1}]""",
        )
        assertEquals(
            listOf(
                "$base/api/Image/series-cover?seriesId=2&apiKey=${Kavita.KEY_MARK}",
                "$base/api/Image/series-cover?seriesId=3&apiKey=${Kavita.KEY_MARK}",   // said to have none (just added): asked anyway
                "$base/api/Image/series-cover?seriesId=4&apiKey=${Kavita.KEY_MARK}",   // nothing said: asked for
                "$base/api/Image/series-cover?seriesId=5&apiKey=${Kavita.KEY_MARK}",
            ),
            KavitaMapping.page(base, items, null, 1, 50).items.map { it.coverUrl },
        )
    }

    @Test fun releaseVolumeAndChapterCovers() {
        val volumes = Http.json.decodeFromString(
            ListSerializer(KavitaVolume.serializer()),
            """[
              {"id":5,"minNumber":1,"maxNumber":1,"coverImage":"v5.png","primaryColor":"#000000","chapters":[
                {"id":31,"minNumber":-100000,"coverImage":"v5_c31.png"}]},
              {"id":6,"minNumber":2,"maxNumber":2,"coverImage":"","chapters":[{"id":32,"minNumber":-100000,"coverImage":"v6_c32.png"}]},
              {"id":7,"minNumber":3,"maxNumber":3,"coverImage":null,"chapters":[{"id":33,"minNumber":-100000,"coverImage":null}]},
              {"id":9,"minNumber":-100000,"maxNumber":-100000,"coverImage":"v9.png","chapters":[
                {"id":41,"minNumber":12,"maxNumber":12,"sortOrder":12,"coverImage":"v9_c41.png"},
                {"id":42,"minNumber":13,"maxNumber":13,"sortOrder":13}]}
            ]""",
        )
        assertEquals(
            listOf(
                "$base/api/Image/volume-cover?volumeId=5&apiKey=${Kavita.KEY_MARK}",
                "$base/api/Image/chapter-cover?chapterId=32&apiKey=${Kavita.KEY_MARK}",
                "$base/api/Image/series-cover?seriesId=2&apiKey=${Kavita.KEY_MARK}",
                "$base/api/Image/chapter-cover?chapterId=41&apiKey=${Kavita.KEY_MARK}",
                "$base/api/Image/series-cover?seriesId=2&apiKey=${Kavita.KEY_MARK}",   // a loose chapter without one
            ),
            KavitaMapping.books(base, "S", 2, 1, volumes, null).map { it.coverUrl },
        )
    }

    @Test fun sorting() {
        fun s(v: String) = KavitaMapping.sort(v).let { it.sortField to it.isAscending }
        assertEquals(2 to false, s("added_desc"))
        assertEquals(2 to true, s("added_asc"))
        assertEquals(4 to false, s("mtime_desc"))
        assertEquals(4 to true, s("mtime_asc"))
        assertEquals(1 to true, s("name"))
        assertEquals(1 to false, s("name_desc"))
    }

    @Test fun filterBody() {
        val body = Http.json.encodeToString(KavitaFilter.serializer(), KavitaMapping.filter("1,4", " 검색 ", "name"))
        assertEquals(
            """{"statements":[{"comparison":5,"field":19,"value":"1,4"},{"comparison":7,"field":1,"value":"검색"}],""" +
                """"combination":1,"sortOptions":{"sortField":1,"isAscending":true},"limitTo":0}""",
            body,
        )
        assertTrue(KavitaMapping.filter(null, "  ", "mtime_desc").statements.isEmpty())
    }

    /** A series name is asked with Matches (7); the libraries keep Contains (5). */
    @Test fun nameIsMatchedNotContained() {
        val s = KavitaMapping.filter("2", "괴력", "name").statements
        assertEquals(listOf(5 to 19, 7 to 1), s.map { it.comparison to it.field })
        assertEquals(listOf("2", "괴력"), s.map { it.value })
        assertEquals(listOf(7 to 1), KavitaMapping.filter(null, "괴력", "name").statements.map { it.comparison to it.field })
    }

    private fun books() = KavitaMapping.books(
        base, "괴력난신", 2, 1,
        Http.json.decodeFromString(
            ListSerializer(KavitaVolume.serializer()),
            """[
              {"id":9,"name":"-100000","minNumber":-100000,"maxNumber":-100000,"hasCoverImage":false,"chapters":[
                {"id":41,"range":"12","minNumber":12,"maxNumber":12,"sortOrder":12,"pages":20,"title":"12","titleName":"","hasCoverImage":true,
                 "files":[{"filePath":"/data/m/c012.cbz","bytes":100,"format":1,"extension":".cbz"}]}]},
              {"id":5,"name":"1","minNumber":1,"maxNumber":1,"hasCoverImage":true,"chapters":[
                {"id":31,"range":"-100000","minNumber":-100000,"maxNumber":-100000,"sortOrder":0,"pages":190,"title":"-100000","titleName":null,
                 "isbn":"","releaseDate":"0001-01-01T00:00:00","createdUtc":"2026-05-01T00:00:00","hasCoverImage":true,
                 "writers":[{"id":1,"name":"작가"}],"genres":[{"id":1,"title":"액션"}],"tags":[],"publishers":null,
                 "files":[{"filePath":"C:\\m\\v01.cbz","bytes":2097152,"format":1}]}]},
              {"id":6,"name":"2","minNumber":2,"maxNumber":2,"hasCoverImage":false,"chapters":[
                {"id":32,"minNumber":-100000,"maxNumber":-100000,"pages":3,"titleName":"둘째 이야기","summary":" 줄거리 ",
                 "releaseDate":"2025-03-04T00:00:00","files":[{"bytes":5,"format":3}]}]},
              {"id":10,"name":"100000","minNumber":100000,"maxNumber":100000,"chapters":[
                {"id":51,"minNumber":-100000,"isSpecial":true,"title":"설정집","files":[{"format":4},{"format":4}]}]}
            ]""",
        ),
        Http.json.decodeFromString(
            KavitaSeriesMetadata.serializer(),
            """{"summary":"시리즈 소개","genres":[{"title":"무협"}],"tags":[{"title":"완결"}],"writers":[{"name":"시리즈 작가"}],
                "publishers":[{"name":"출판사"}],"releaseYear":2019,"webLinks":"","totalCount":3}""",
        ),
    )

    @Test fun booksOfASeries() {
        val b = books()
        assertEquals(listOf(31L, 32L, 41L, 51L), b.map { it.id })   // volumes, loose chapters, specials
        assertEquals(listOf("괴력난신 1권", "둘째 이야기", "괴력난신 12화", "설정집"), b.map { it.name })
        val one = b[0]
        assertEquals("작가", one.author)
        assertEquals("v01.cbz", one.fileName)
        assertEquals("cbz", one.fileFormat)
        assertEquals(2097152L, one.fileSize)
        assertEquals(190, one.pageCount)
        assertEquals("2026-05-01T00:00:00Z", one.fileMtime)
        assertEquals("$base/api/Image/volume-cover?volumeId=5&apiKey=${Kavita.KEY_MARK}", one.coverUrl)     // a volume's own file
        assertEquals("$base/api/Download/chapter?chapterId=31", KavitaApi(server()).downloadUrl(one))
        assertEquals(listOf("액션"), one.about.categories)
        assertEquals(listOf("완결"), one.about.tags)          // from the series
        assertEquals("출판사", one.about.publisher)
        assertEquals("2019", one.about.publishedDate)
        assertNull(one.about.isbn)
        assertEquals("시리즈 소개", one.summary)
        assertTrue(one.readable)
        assertEquals("줄거리", b[1].summary)
        assertEquals("2025-03-04", b[1].about.publishedDate)
        assertEquals("epub", b[1].fileFormat)
        assertEquals("시리즈 작가", b[1].author)
        assertEquals("$base/api/Image/series-cover?seriesId=2&apiKey=${Kavita.KEY_MARK}", b[1].coverUrl)     // volume without a cover
        assertEquals("$base/api/Image/chapter-cover?chapterId=41&apiKey=${Kavita.KEY_MARK}", b[2].coverUrl)
        assertFalse(b[3].readable)                            // two files in one chapter
    }

    @Test fun namesWithTitles() {
        val v = KavitaVolume(1, minNumber = 2.0, maxNumber = 2.0)
        val comic = com.oasisreader.app.data.KavitaChapter(
            1, minNumber = -100000.0, titleName = "새 장", files = listOf(KavitaFile(format = 1)),
        )
        assertEquals("S 2권 · 새 장", KavitaMapping.name("S", v, comic))
        assertEquals("S 2권 3.5화", KavitaMapping.name("S", v, comic.copy(minNumber = 3.5, maxNumber = 3.5, titleName = " ")))
        assertEquals("S", KavitaMapping.name("S", KavitaVolume(2, minNumber = -100000.0), comic.copy(titleName = null)))
    }

    @Test fun fileKinds() {
        assertEquals("zip", KavitaMapping.format(listOf(KavitaFile(format = 0), KavitaFile(format = 0))))
        assertEquals("cbr", KavitaMapping.format(listOf(KavitaFile(filePath = "/a/b.CBR", format = 1))))
        assertEquals("cbz", KavitaMapping.format(listOf(KavitaFile(format = 1))))
        assertEquals("pdf", KavitaMapping.format(listOf(KavitaFile(format = 4))))
        assertNull(KavitaMapping.format(null))
    }

    @Test fun versionAndErrors() {
        assertEquals("0.8.9.1", KavitaMapping.version("\"0.8.9.1\""))
        assertEquals("0.8.9.1", KavitaMapping.version("0.8.9.1\n"))
        assertTrue(Kavita.errorText(401).contains("Auth Key"))
        assertTrue(Kavita.errorText(403, download = true).contains("받기 권한"))
        assertFalse(Kavita.errorText(403).contains("받기"))
    }
}
