package com.oasisreader.app.meta

/**
 * 132: when a list that stays on the screen should look at the server again, and what to do with
 * what it says. Plain data, no screen: the screen asks [due], the loader asks [judge]. [R] is the
 * answer that waits ([pending]) while the reader is further down the list.
 */
internal class ListFreshness<R : Any>(private val staleMs: Long = STALE_MS) {
    /** When the first page last came (0: not yet). */
    var fetchedAt = 0L
        private set

    /** A newer first page that was not put on the list because the reader was not at the top. */
    var pending: R? = null

    enum class Verdict { SAME, REPLACE, DEFER }

    fun mark(now: Long) { fetchedAt = now }

    /** A list that is made anew has nothing waiting. */
    fun reset(now: Long) { fetchedAt = now; pending = null }

    /** Is the first page older than the limit? */
    fun due(now: Long): Boolean = fetchedAt != 0L && now - fetchedAt > staleMs

    /**
     * The first page that is on the list ([old], by key) against the one just asked for ([fresh]).
     * Not the same: at the top the list is changed at once, further down it waits ([DEFER]).
     */
    fun judge(old: List<String>, fresh: List<String>, oldTotal: Int?, freshTotal: Int?, atTop: Boolean): Verdict = when {
        old == fresh && oldTotal == freshTotal -> Verdict.SAME
        atTop -> Verdict.REPLACE
        else -> Verdict.DEFER
    }

    companion object {
        const val STALE_MS = 60_000L
    }
}
