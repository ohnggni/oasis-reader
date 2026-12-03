package com.oasisreader.app

import com.oasisreader.app.audio.audioDate
import com.oasisreader.app.audio.parseSeriesTotal
import com.oasisreader.app.audio.readFilterParam
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioShelfTest {
    @Test fun readFilterGoesToTheServer() {
        assertEquals("exclude_read", readFilterParam("listening"))
        assertEquals("only_read", readFilterParam("done"))
        assertNull(readFilterParam(""))
        assertNull(readFilterParam("other"))
    }

    private fun totals(json: String) = parseSeriesTotal(Json.parseToJsonElement(json).jsonObject)

    @Test fun seriesTotalIsTheScreensCount() {
        assertEquals(37, totals("""{"success":true,"total_series_count":37,"total_book_count":120}"""))
        assertEquals(0, totals("""{"success":true,"total_series_count":0,"total_book_count":0}"""))
        assertEquals(5, totals("""{"total_series_count":"5"}"""))
    }

    @Test fun seriesTotalMissingOrFailedIsNull() {
        assertNull(totals("""{"success":true,"total_book_count":120}"""))
        assertNull(totals("""{"success":false,"total_series_count":9}"""))
        assertNull(totals("""{"total_series_count":-1}"""))
    }

    private val seoul = java.time.ZoneId.of("Asia/Seoul")
    private val utc = java.time.ZoneOffset.UTC

    @Test fun dateFromPlainStamp() {
        assertEquals("2026.11.28", audioDate("2026-11-28 07:58:00", utc))
        assertEquals("2026.1.5", audioDate("2026-01-05 00:00:00", utc))
        assertEquals("2026.11.28", audioDate(" 2026-11-28 07:58:00 ", seoul))
    }

    @Test fun dateFromHttpStamp() {
        assertEquals("2026.12.3", audioDate("Thu, 03 Dec 2026 07:58:00 GMT", utc))
    }

    @Test fun dateFollowsThePhonesZone() {
        assertEquals("2026.12.4", audioDate("Thu, 03 Dec 2026 20:00:00 GMT", seoul))
        assertEquals("2026.11.29", audioDate("2026-11-28 20:00:00", seoul))
    }

    @Test fun unreadableDateIsNull() {
        assertNull(audioDate(null)); assertNull(audioDate("")); assertNull(audioDate("어제")); assertNull(audioDate("2026-13-45 00:00:00"))
    }
}
