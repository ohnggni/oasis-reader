package com.oasisreader.app.data

/**
 * 123: the address of any page of a paged OPDS list, worked out from the first page and its
 * "next" link (the one query value that is the current page + 1 is the page number). Plain data.
 */
class OpdsPageUrls private constructor(
    private val path: String,
    private val query: List<Pair<String, String?>>,
    private val param: String,
    private val firstValue: Int,   // the page number of the first page: 0 or 1
) {
    /** The address of page [page] (the first page is 1). */
    fun at(page: Int): String {
        val value = (firstValue + page - 1).toString()
        var done = false
        val q = query.joinToString("&") { (k, v) ->
            if (!done && k == param) { done = true; "$k=$value" } else if (v == null) k else "$k=$v"
        }
        return if (q.isEmpty()) path else "$path?$q"
    }

    companion object {
        private fun split(url: String): Pair<String, List<Pair<String, String?>>> {
            val clean = url.replace("&amp;", "&").substringBefore('#')
            val path = clean.substringBefore('?')
            val query = if ('?' in clean) clean.substringAfter('?') else ""
            val pairs = query.split('&').filter { it.isNotEmpty() }.map { part ->
                if ('=' in part) part.substringBefore('=') to part.substringAfter('=') else part to null
            }
            return path to pairs
        }

        /** Null when the page number cannot be told for sure. */
        fun find(firstUrl: String, nextUrl: String): OpdsPageUrls? {
            val (_, first) = split(firstUrl)
            val (path, next) = split(nextUrl)
            var found: Pair<String, Int>? = null
            for ((k, v) in next) {
                val n = v?.takeIf { s -> s.isNotEmpty() && s.all { it.isDigit() } && s.length < 9 }?.toInt() ?: continue
                val f = first.firstOrNull { it.first == k }?.second
                val base = when {
                    f == null -> if (n == 2) 1 else continue
                    f.all { it.isDigit() } && f.isNotEmpty() && f.length < 9 && f.toInt() + 1 == n -> f.toInt()
                    else -> continue
                }
                if (base != 0 && base != 1) continue
                if (found != null && found.first != k) return null   // two numbers move: not sure which
                if (found == null) found = k to base
            }
            val (param, base) = found ?: return null
            // everything else in the address must be the same on both pages
            val rest = next.filter { it.first != param }
            val restFirst = first.filter { it.first != param }
            if (rest != restFirst) return null
            return OpdsPageUrls(path, next, param, base)
        }
    }
}

/** How a long OPDS list is laid out in places (123): its size, the page size and the page addresses. */
class OpdsSlotPlan(val total: Int, val pageSize: Int, val urls: OpdsPageUrls) {
    companion object {
        /** Null when the list has to be read page after page as before. */
        fun of(feed: OpdsFeed): OpdsSlotPlan? {
            val total = feed.totalResults ?: return null
            val count = feed.entries.size
            val next = feed.next ?: return null
            if (count <= 0 || total <= count) return null
            val urls = OpdsPageUrls.find(feed.url, next) ?: return null
            val size = feed.itemsPerPage?.takeIf { it > 0 } ?: count
            return OpdsSlotPlan(total, size, urls)
        }
    }
}
