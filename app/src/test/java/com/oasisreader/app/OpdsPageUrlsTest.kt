package com.oasisreader.app

import com.oasisreader.app.data.OpdsEntry
import com.oasisreader.app.data.OpdsFeed
import com.oasisreader.app.data.OpdsPageUrls
import com.oasisreader.app.data.OpdsSlotPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OpdsPageUrlsTest {
    @Test fun kavitaFirstPageWithoutParameter() {
        val u = OpdsPageUrls.find("http://h/api/opds/K/libraries/3", "http://h/api/opds/K/libraries/3?pageNumber=2")!!
        assertEquals("http://h/api/opds/K/libraries/3?pageNumber=2", u.at(2))
        assertEquals("http://h/api/opds/K/libraries/3?pageNumber=9", u.at(9))
    }

    @Test fun zeroBasedPages() {
        val u = OpdsPageUrls.find("http://h/feed?page=0", "http://h/feed?page=1")!!
        assertEquals("http://h/feed?page=3", u.at(4))
        assertEquals("http://h/feed?page=0", u.at(1))
    }

    @Test fun oneBasedWithParameterOnFirstPage() {
        val u = OpdsPageUrls.find("http://h/feed?page=1", "http://h/feed?page=2")!!
        assertEquals("http://h/feed?page=7", u.at(7))
    }

    @Test fun ampersandEntitiesAndOtherParameters() {
        val u = OpdsPageUrls.find("http://h/f?sort=a&amp;n=1", "http://h/f?sort=a&amp;n=2")!!
        assertEquals("http://h/f?sort=a&n=5", u.at(5))
        val v = OpdsPageUrls.find("http://h/f?sort=a", "http://h/f?sort=a&amp;pageNumber=2")!!
        assertEquals("http://h/f?sort=a&pageNumber=4", v.at(4))
    }

    @Test fun notSureGivesNull() {
        assertNull(OpdsPageUrls.find("http://h/f", "http://h/f/page/2"))                 // number in the path
        assertNull(OpdsPageUrls.find("http://h/f?offset=0", "http://h/f?offset=20"))     // not page + 1
        assertNull(OpdsPageUrls.find("http://h/f?a=1&b=1", "http://h/f?a=2&b=2"))        // two numbers move
        assertNull(OpdsPageUrls.find("http://h/f?q=x&page=1", "http://h/f?q=y&page=2"))  // something else differs
        assertNull(OpdsPageUrls.find("http://h/f?page=4", "http://h/f?page=5"))          // not the first page
    }

    private fun feed(n: Int, total: Int?, per: Int? = null, next: String? = "http://h/l?pageNumber=2", url: String = "http://h/l") =
        OpdsFeed(url, "t", List(n) { OpdsEntry("e$it", "t$it") }, next, null, total, per)

    @Test fun planNeedsSizeNextAndAddress() {
        val p = OpdsSlotPlan.of(feed(20, 95))!!
        assertEquals(95, p.total); assertEquals(20, p.pageSize)
        assertEquals(50, OpdsSlotPlan.of(feed(20, 95, per = 50))!!.pageSize)
        assertNull(OpdsSlotPlan.of(feed(20, null)))
        assertNull(OpdsSlotPlan.of(feed(20, 20)))                       // all of it is here
        assertNull(OpdsSlotPlan.of(feed(20, 95, next = null)))
        assertNull(OpdsSlotPlan.of(feed(20, 95, next = "http://h/l/2")))
        assertNull(OpdsSlotPlan.of(feed(0, 95)))
        assertNotNull(OpdsSlotPlan.of(feed(20, 95, per = 0)))           // 0 is no size: the first page's
    }
}
