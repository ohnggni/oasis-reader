package com.oasisreader.app

import com.oasisreader.app.meta.PageSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageSlotsTest {
    private fun slots(total: Int = 100, size: Int = 10) = PageSlots<String> { it }.apply { start(total, size) }
    private fun page(p: Int, size: Int = 10) = List(size) { "s${(p - 1) * size + it}" }

    @Test fun pageOfAndGet() {
        val s = slots()
        assertEquals(1, s.pageOf(0)); assertEquals(1, s.pageOf(9)); assertEquals(2, s.pageOf(10)); assertEquals(10, s.pageOf(99))
        assertNull(s.get(15))
        val e = s.epoch
        assertTrue(s.put(2, e, page(2)))
        assertEquals("s15", s.get(15)); assertNull(s.get(9)); assertNull(s.get(20))
        assertNull(s.get(-1)); assertNull(s.get(100))
    }

    @Test fun pageCountRoundsUp() {
        assertEquals(10, slots(100, 10).pageCount)
        assertEquals(11, slots(101, 10).pageCount)
        assertEquals(0, slots(0, 10).pageCount)
        assertFalse(slots(0, 10).active)
    }

    @Test fun pickTakesMissingVisiblePagesOnly() {
        val s = slots()
        val e = s.epoch
        s.put(1, e, page(1))
        assertEquals(listOf(2), s.pick(5, 14))
        // 2 is on its way now: not asked twice
        assertEquals(emptyList<Int>(), s.pick(5, 14))
    }

    @Test fun pickAsksForTwoAtMost() {
        val s = slots()
        assertEquals(listOf(1, 2), s.pick(0, 35))
        assertEquals(emptyList<Int>(), s.pick(0, 35))
        s.failed(1, s.epoch)
        assertEquals(listOf(1), s.pick(0, 35))
    }

    @Test fun pageThatCameFreesARoom() {
        val s = slots()
        assertEquals(listOf(3, 4), s.pick(25, 45))
        s.put(3, s.epoch, page(3))
        assertEquals(listOf(5), s.pick(25, 55))
    }

    @Test fun positionsPastTheEndAreClamped() {
        val s = slots()
        assertEquals(listOf(10), s.pick(95, 400))
    }

    @Test fun overlapLeavesAnEmptySlotAndKeepsPlaces() {
        val s = slots()
        val e = s.epoch
        s.put(1, e, page(1))
        // page 2 repeats s9 (moved down meanwhile) in its first place
        s.put(2, e, listOf("s9") + page(2).drop(1))
        assertNull(s.get(10))
        assertEquals("s11", s.get(11))
        assertEquals("s19", s.get(19))
    }

    @Test fun repeatInsideOnePageIsLeftEmptyToo() {
        val s = slots()
        s.put(1, s.epoch, listOf("a", "a", "b"))
        assertEquals("a", s.get(0)); assertNull(s.get(1)); assertEquals("b", s.get(2))
    }

    @Test fun lateAnswerForAnOlderListIsDropped() {
        val s = slots()
        val old = s.epoch
        s.start(50, 10)
        assertFalse(s.put(1, old, page(1)))
        assertNull(s.get(0))
        assertEquals(5, s.pageCount)
        s.failed(1, old)   // does not disturb the new list
        assertEquals(listOf(1, 2), s.pick(0, 20))
    }

    @Test fun resetClearsEverything() {
        val s = slots()
        s.put(1, s.epoch, page(1))
        s.reset()
        assertFalse(s.active); assertNull(s.get(0)); assertEquals(emptyList<Int>(), s.pick(0, 10))
    }

    @Test fun oversizedPageIsCut() {
        val s = slots()
        s.put(1, s.epoch, page(1, 15))
        assertEquals("s9", s.get(9))
        assertNull(s.get(10))
    }
}
