package com.oasisreader.app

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
}
