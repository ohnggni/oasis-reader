package com.oasisreader.app

import com.oasisreader.app.meta.ListFreshness
import com.oasisreader.app.meta.ListFreshness.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListFreshnessTest {
    @Test fun dueOnlyAfterTheLimit() {
        val f = ListFreshness<String>()
        assertFalse(f.due(1_000_000))          // nothing fetched yet
        f.mark(1_000_000)
        assertFalse(f.due(1_000_000 + 60_000)) // exactly 60 s: not over
        assertTrue(f.due(1_000_000 + 60_001))
        f.mark(1_100_000)
        assertFalse(f.due(1_100_000 + 30_000))
    }

    @Test fun sameListChangesNothing() {
        val f = ListFreshness<String>()
        assertEquals(Verdict.SAME, f.judge(listOf("a", "b"), listOf("a", "b"), 10, 10, atTop = true))
        assertEquals(Verdict.SAME, f.judge(listOf("a", "b"), listOf("a", "b"), 10, 10, atTop = false))
        assertEquals(Verdict.SAME, f.judge(emptyList(), emptyList(), null, null, atTop = false))
    }

    @Test fun newBookAtTheTopReplacesAtOnce() {
        val f = ListFreshness<String>()
        assertEquals(Verdict.REPLACE, f.judge(listOf("a", "b"), listOf("n", "a"), 10, 11, atTop = true))
    }

    @Test fun furtherDownItWaits() {
        val f = ListFreshness<String>()
        assertEquals(Verdict.DEFER, f.judge(listOf("a", "b"), listOf("n", "a"), 10, 11, atTop = false))
    }

    @Test fun sameKeysButAnotherSizeCounts() {
        val f = ListFreshness<String>()
        assertEquals(Verdict.REPLACE, f.judge(listOf("a"), listOf("a"), 1, 2, atTop = true))
        assertEquals(Verdict.DEFER, f.judge(listOf("a"), listOf("a"), 1, 2, atTop = false))
    }

    @Test fun reorderedIsAChange() {
        val f = ListFreshness<String>()
        assertEquals(Verdict.REPLACE, f.judge(listOf("a", "b"), listOf("b", "a"), 2, 2, atTop = true))
    }

    @Test fun aNewListForgetsWhatWaited() {
        val f = ListFreshness<String>()
        f.pending = "later"
        f.reset(5_000)
        assertNull(f.pending)
        assertFalse(f.due(5_000 + 60_000))
    }
}
