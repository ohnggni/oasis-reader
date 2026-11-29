package com.oasisreader.app.ai

import com.oasisreader.app.reader.HtmlEntities

/**
 * A chapter's HTML as the text that is sent to be summarized: one line per paragraph. Search has
 * its own reading of a chapter ([com.oasisreader.app.reader.BookSearch.chapterText]), which must
 * stay as the page script counts it — this one is free to add line breaks.
 */
object ChapterText {
    private val BODY = Regex("(?is)<body\\b[^>]*>(.*)</body>")
    private val COMMENT = Regex("(?s)<!--.*?-->")
    // the self-closing form first: "<script/>" must not take everything up to a later "</script>"
    private val EMPTY_CODE = Regex("(?is)<(?:script|style)\\b[^>]*/>")
    private val CODE = Regex("(?is)<script\\b.*?</script\\s*>|<style\\b.*?</style\\s*>")
    private val SOURCE_SPACE = Regex("[ \\t\\r\\n]+")
    private val BLOCK_END = Regex("(?i)</(?:p|div|h[1-6]|li|blockquote)\\s*>|<(?:p|div|h[1-6]|li|blockquote)\\b[^>]*/>|<br\\b[^>]*>")
    private val TAG = Regex("<[^>]+>")

    fun of(html: String): String {
        val body = BODY.find(html)?.groupValues?.get(1) ?: html
        val marked = body.replace(COMMENT, "").replace(EMPTY_CODE, "").replace(CODE, "")
            .replace(SOURCE_SPACE, " ")   // a line break in the source is only a space
            .replace(BLOCK_END, "\n")
            .replace(TAG, "")
        return HtmlEntities.decode(marked)
            .replace(' ', ' ')
            .lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    /** The page script's own measure of "at the end of the chapter". */
    private const val READ_ALL = 0.999f

    /** A paragraph that began this far before the reader's place is cut inside rather than left out. */
    private const val LONG_PARAGRAPH = 500

    /**
     * [text] up to the reader's place, [fraction] of the way through the chapter: it ends with the
     * last paragraph that is wholly before the place. Inside a very long paragraph it ends after a
     * sentence (or at a space). Nothing past the place is ever included.
     */
    fun upTo(text: String, fraction: Float): String {
        if (fraction >= READ_ALL) return text
        val at = (text.length * fraction.coerceAtLeast(0f)).toInt()
        if (at <= 0) return ""
        val whole = text.lastIndexOf('\n', at).coerceAtLeast(0)   // where that paragraph ends
        val began = if (whole == 0) 0 else whole + 1
        if (at - began <= LONG_PARAGRAPH) return text.substring(0, whole)
        val window = text.substring(began, at)
        val sentence = window.indexOfLast { it in SENTENCE_END }
        val space = window.lastIndexOf(' ')
        var end = began + when {
            sentence >= 0 -> sentence + 1
            space >= 0 -> space
            else -> window.length
        }
        // never between the two halves of one character
        if (text[end - 1].isHighSurrogate()) end--
        return text.substring(0, end)
    }

    private const val SENTENCE_END = ".?!。…"

    /** About this many characters go in one request. */
    const val PIECE = 30_000

    /**
     * [text] in pieces of at most [max] characters, cut between paragraphs. A single paragraph
     * longer than that is cut after a sentence (or at a space). A short last piece joins the one
     * before it, which may then be up to a fifth longer.
     */
    fun split(text: String, max: Int = PIECE): List<String> {
        if (text.length <= max + max / 5) return listOf(text)
        val out = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() {
            if (cur.isNotEmpty()) out.add(cur.toString())
            cur.setLength(0)
        }
        for (line in text.split('\n')) {
            for (part in cut(line, max)) {
                if (cur.isNotEmpty() && cur.length + 1 + part.length > max) flush()
                if (cur.isNotEmpty()) cur.append('\n')
                cur.append(part)
            }
        }
        flush()
        if (out.size > 1) {
            val last = out.last()
            val before = out[out.size - 2]
            if (last.length < max / 5 && before.length + 1 + last.length <= max + max / 5) {
                out.removeAt(out.size - 1)
                out[out.size - 1] = "$before\n$last"
            }
        }
        return out
    }

    private fun cut(line: String, max: Int): List<String> {
        if (line.length <= max) return listOf(line)
        val out = ArrayList<String>()
        var from = 0
        while (line.length - from > max) {
            val window = line.substring(from, from + max)
            val sentence = window.indexOfLast { it in SENTENCE_END }
            val space = window.lastIndexOf(' ')
            var end = when {
                sentence >= max / 2 -> sentence + 1
                space >= max / 2 -> space
                else -> max
            }
            // never between the two halves of one character
            if (end > 1 && window[end - 1].isHighSurrogate()) end--
            out.add(line.substring(from, from + end).trim())
            from += end
        }
        out.add(line.substring(from).trim())
        return out.filter { it.isNotEmpty() }
    }
}
