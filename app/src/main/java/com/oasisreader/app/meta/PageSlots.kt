package com.oasisreader.app.meta

/**
 * 121: a long list whose size is known (the server's total) but whose pages come as they are
 * looked at. Position i belongs to page i / pageSize + 1; what has not come is an empty slot.
 * Plain data, no screen: the list asks [get], the loader asks [pick] for what to fetch next.
 */
internal class PageSlots<T : Any>(private val keyOf: (T) -> String) {
    var size = 0
        private set
    var pageSize = 0
        private set

    /** Raised by every [start] and [reset]: an answer for an older list is dropped. */
    var epoch = 0
        private set

    val active: Boolean get() = size > 0 && pageSize > 0
    val pageCount: Int get() = if (active) (size + pageSize - 1) / pageSize else 0

    private val pages = HashMap<Int, List<T?>>()
    private val seen = HashSet<String>()
    private val flying = HashSet<Int>()

    fun reset() {
        size = 0; pageSize = 0
        pages.clear(); seen.clear(); flying.clear()
        epoch++
    }

    fun start(total: Int, pageSize: Int) {
        reset()
        if (total > 0 && pageSize > 0) { size = total; this.pageSize = pageSize }
    }

    fun pageOf(index: Int): Int = if (pageSize > 0) index / pageSize + 1 else 1

    fun isLoaded(page: Int) = page in pages

    /** Every place has its page. */
    val complete: Boolean get() = active && pages.size >= pageCount

    /** What has come, in list order (empty places left out). */
    fun loadedItems(): List<T> = pages.keys.sorted().flatMap { p -> pages.getValue(p).filterNotNull() }

    /** The places of the pages from [first] to [last] (places) whose page has not come, as page numbers. */
    fun missing(first: Int, last: Int): List<Int> {
        if (!active) return emptyList()
        val lo = pageOf(first.coerceIn(0, size - 1))
        val hi = pageOf(last.coerceIn(0, size - 1))
        return (lo..hi).filter { it !in pages }
    }

    /** The place of the item with [key], among what has come; null when it is not here. */
    fun indexOf(key: String): Int? {
        for (p in pages.keys.sorted()) {
            val i = pages.getValue(p).indexOfFirst { it != null && keyOf(it) == key }
            if (i >= 0) return (p - 1) * pageSize + i
        }
        return null
    }

    /** The item at [index]; null when its page has not come, or the slot was left empty. */
    fun get(index: Int): T? {
        if (!active || index < 0 || index >= size) return null
        return pages[pageOf(index)]?.getOrNull(index % pageSize)
    }

    /**
     * The pages to fetch for what is on the screen ([first]..[last]): those not here and not on
     * their way, at most [MAX_FLYING] on the way together. They count as on their way from now on.
     */
    fun pick(first: Int, last: Int): List<Int> {
        if (!active) return emptyList()
        val room = MAX_FLYING - flying.size
        if (room <= 0) return emptyList()
        val lo = pageOf(first.coerceIn(0, size - 1))
        val hi = pageOf(last.coerceIn(0, size - 1))
        val want = (lo..hi).filter { it !in pages && it !in flying }.take(room)
        flying.addAll(want)
        return want
    }

    /**
     * A page came. A series that is already in another page (new files moved it meanwhile) is
     * left as an empty slot, so the places of the others stay. False: the answer was too late.
     */
    fun put(page: Int, forEpoch: Int, items: List<T>): Boolean {
        if (forEpoch != epoch || !active || page < 1 || page > pageCount) return false
        flying.remove(page)
        if (page in pages) return true   // a second answer for the page: the first one stands
        pages[page] = items.take(pageSize).map { if (seen.add(keyOf(it))) it else null }
        return true
    }

    /** A page did not come: it may be asked for again. */
    fun failed(page: Int, forEpoch: Int) {
        if (forEpoch == epoch) flying.remove(page)
    }

    companion object {
        const val MAX_FLYING = 2
    }
}
