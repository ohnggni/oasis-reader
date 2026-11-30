package com.oasisreader.app

import com.oasisreader.app.reader.ReaderTranslate
import com.oasisreader.app.reader.TrView
import org.junit.Assert.assertEquals
import org.junit.Test

/** 116: 원문 · 번역 · 대역 from the two switches kept for a book. */
class TranslateViewTest {

    @Test fun viewFromTheTwoSwitches() {
        assertEquals(TrView.ORIGINAL, TrView.of(on = false, pair = false))
        assertEquals(TrView.ORIGINAL, TrView.of(on = false, pair = true))   // pair is only remembered
        assertEquals(TrView.TRANSLATED, TrView.of(on = true, pair = false))
        assertEquals(TrView.PAIR, TrView.of(on = true, pair = true))
    }

    @Test fun menuOrder() {
        assertEquals(listOf("원문", "번역", "대역"), TrView.entries.map { it.label })
    }

    @Test fun keysPerBook() {
        assertEquals("tr_on_b1", ReaderTranslate.onKey("b1"))   // as before 116
        assertEquals("tr_pair_b1", ReaderTranslate.pairKey("b1"))
    }
}
