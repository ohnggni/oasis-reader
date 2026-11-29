package com.oasisreader.app.ai

/**
 * The chapters before the one being read, as their summaries (여기까지 줄거리): the kept ones are
 * used, the others made once and kept. No Android and no network: the caller reads, asks and keeps.
 */
object StorySoFar {
    /** More new chapter summaries than this are not started without asking. */
    const val ASK_FIRST = 20

    /** An earlier chapter with something to tell. [summary] is null when it is still to be made. */
    data class Chapter(val spine: Int, val summary: String?)

    data class Plan(val chapters: List<Chapter>, val unread: Int = 0) {
        val toMake: Int get() = chapters.count { it.summary == null }
    }

    /** [summaries] in the book's order; [left] earlier chapters could not be summarized. */
    data class Filled(val summaries: List<String>, val left: Int)

    /**
     * Chapters 0 until [here]. [text] is read only for a chapter without a kept summary: one with no
     * words (a cover, a picture) is passed over, one that cannot be read is counted in [Plan.unread].
     */
    suspend fun plan(here: Int, kept: suspend (Int) -> String?, text: suspend (Int) -> String?): Plan {
        val out = ArrayList<Chapter>()
        var unread = 0
        for (i in 0 until here) {
            val have = kept(i)
            if (have != null) {
                out.add(Chapter(i, have))
                continue
            }
            val words = text(i)
            if (words == null) unread++
            else if (words.isNotBlank()) out.add(Chapter(i, null))
        }
        return Plan(out, unread)
    }

    /**
     * Makes the missing summaries one after another, each handed to [keep] as soon as it is there,
     * so what was made stays when this is cancelled or fails. A chapter the service will not
     * summarize is left out; any other failure ends the work. [progress]: which new one (1-based)
     * of how many.
     */
    suspend fun fill(
        plan: Plan,
        text: suspend (Int) -> String?,
        make: suspend (String) -> String,
        keep: suspend (Int, String) -> Unit,
        progress: (Int, Int) -> Unit = { _, _ -> },
    ): Filled {
        val total = plan.toMake
        var n = 0
        var left = plan.unread
        val out = ArrayList<String>(plan.chapters.size)
        for (c in plan.chapters) {
            if (c.summary != null) {
                out.add(c.summary)
                continue
            }
            progress(++n, total)
            val words = text(c.spine)
            if (words.isNullOrBlank()) {
                left++
                continue
            }
            val made = try {
                make(words)
            } catch (e: ChapterSummarizer.Failed) {
                if (!e.refused) throw e
                left++
                continue
            }
            keep(c.spine, made)
            out.add(made)
        }
        return Filled(out, left)
    }
}
