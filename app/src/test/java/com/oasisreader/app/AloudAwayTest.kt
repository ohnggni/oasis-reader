package com.oasisreader.app

import com.oasisreader.app.reader.AloudAway
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AloudAwayTest {
    @Test fun matchKeepsTextAndPlace() {
        val m = AloudAway.matchOf(listOf("가.", "나.", "다.", "라."), 2)!!
        assertEquals("다.", m.first)
        assertEquals(0.5f, m.second, 0.0001f)
    }

    @Test fun matchOutOfRangeIsNull() {
        assertNull(AloudAway.matchOf(emptyList(), 0))
        assertNull(AloudAway.matchOf(listOf("가."), 3))
    }

    @Test fun gaugeRunsOnlyWhenShownFreeAndReading() {
        assertTrue(AloudAway.gaugeRuns(1, hold = false, playing = true))
        assertFalse(AloudAway.gaugeRuns(1, hold = true, playing = true))    // a panel or a question is open
        assertFalse(AloudAway.gaugeRuns(2, hold = false, playing = true))   // a selection / a note is open
        assertFalse(AloudAway.gaugeRuns(1, hold = false, playing = false))  // paused: the buttons wait
        assertFalse(AloudAway.gaugeRuns(0, hold = false, playing = true))
    }
}
