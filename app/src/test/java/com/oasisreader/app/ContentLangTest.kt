package com.oasisreader.app

import com.oasisreader.app.reader.ChapterDoc
import com.oasisreader.app.reader.ReaderConfig
import com.oasisreader.app.reader.ReaderHtml
import com.oasisreader.app.reader.ReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The book's language on the chapter's text, for hyphenation. */
class ContentLangTest {

    @Test fun tidied() {
        assertEquals("en", ReaderHtml.langTag("en"))
        assertEquals("en-US", ReaderHtml.langTag(" en_us "))
        assertEquals("zh-Hant-TW", ReaderHtml.langTag("ZH-hant-tw"))
        assertEquals("en", ReaderHtml.langTag("eng"))
        assertEquals("fr-CA", ReaderHtml.langTag("fre-CA"))
    }

    @Test fun oddOnesAreLeftOut() {
        listOf(null, "", "  ", "english", "e", "en US", "en-", "ko, en", "und", "zxx", "\"><x").forEach {
            assertNull("$it", ReaderHtml.langTag(it))
        }
    }

    @Test fun wrongLanguageOverKoreanTextIsLeftOut() {
        assertNull(ReaderHtml.contentLang("en", "<p class=\"calibre\">한국어 책인데 영어라고 적혀 있다. 漢字도 있다.</p>"))
        assertEquals("en", ReaderHtml.contentLang("en", "<p>An English page with one 낱말 in it.</p>"))
        assertEquals("ko", ReaderHtml.contentLang("ko", "<p>한국어</p>"))
        assertEquals("ja", ReaderHtml.contentLang("ja", "<p>日本語の本です。</p>"))
        assertEquals("de", ReaderHtml.contentLang("de", "<p><img src=\"a.png\"/></p>"))
    }

    private fun page(bookLang: String?) = ReaderHtml.build(
        ChapterDoc("https://x/a.xhtml", "<p>Words.</p>", "c", emptyList(), ""),
        ReaderConfig(paged = true, fontPx = 18, start = 0f, padTop = 72, padBottom = 40, fontFamily = "serif", highlights = emptyList(), colors = ReaderHtml.COLORS, docUrl = "https://x/a.xhtml", bookLang = bookLang),
        null, true, ReaderTheme.PAPER,
    )

    @Test fun onTheTextOnly() {
        assertTrue(page("en_US").contains("<html lang=\"ko\""))
        assertTrue(page("en_US").contains("<div id=\"content\" class=\"c\" lang=\"en-US\">"))
        assertTrue(page(null).contains("<div id=\"content\" class=\"c\">"))
    }
}
