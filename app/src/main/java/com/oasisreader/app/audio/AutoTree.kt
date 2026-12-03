package com.oasisreader.app.audio

/**
 * The browse tree Android Auto shows (TODO 127), as plain data: no Media3, no database, so it can
 * be tested. [AutoLibrary] turns these nodes into media items.
 *
 * root: ▶ 이어 듣기 (the last book heard, plays at once) · 📚 서재 오디오북 (latest heard first) ·
 * ⬇️ 받은 오디오북. A book opens to ▶ 이어 듣기 and then its chapters (or tracks).
 */
internal object AutoTree {
    const val ROOT = "root"
    const val RESUME = "resume"
    const val LIBRARY = "lib"
    const val DOWNLOADS = "dl"

    fun book(rowId: String) = "book:$rowId"
    fun play(rowId: String) = "play:$rowId"
    fun chapter(rowId: String, index: Int) = "ch:$rowId:$index"

    /** What a media id asks for. */
    sealed interface Target {
        /** ▶ 이어 듣기 at the root. */
        data object Resume : Target
        data class Play(val rowId: String) : Target
        data class Chapter(val rowId: String, val index: Int) : Target
    }

    /** The playable target of [mediaId]; null for the folders and for ids that are not ours. */
    fun parse(mediaId: String): Target? = when {
        mediaId == RESUME -> Target.Resume
        mediaId.startsWith("play:") -> mediaId.removePrefix("play:").takeIf { it.isNotEmpty() }?.let { Target.Play(it) }
        mediaId.startsWith("ch:") -> {
            val rest = mediaId.removePrefix("ch:")
            val cut = rest.lastIndexOf(':')
            val index = rest.substring(cut + 1).toIntOrNull()
            if (cut <= 0 || index == null || index < 0) null else Target.Chapter(rest.substring(0, cut), index)
        }
        else -> null
    }

    /** The row id of a "book:" folder id; null for others. */
    fun bookOf(mediaId: String): String? = mediaId.removePrefix("book:").takeIf { mediaId.startsWith("book:") && it.isNotEmpty() }

    /** An audiobook of the 서재 as the tree needs it. */
    data class Row(val id: String, val title: String, val author: String?, val lastReadAt: Long?, val addedAt: Long)

    /** One entry of a list; [artRowId] = the row whose cover goes with it (null: none). */
    data class Node(
        val id: String, val title: String, val subtitle: String? = null,
        val browsable: Boolean, val playable: Boolean, val artRowId: String? = null,
    )

    /** Latest heard first; books not heard yet after them, newest added first. */
    fun recent(rows: List<Row>): List<Row> =
        rows.filter { it.lastReadAt != null }.sortedByDescending { it.lastReadAt } +
            rows.filter { it.lastReadAt == null }.sortedByDescending { it.addedAt }

    /** The book ▶ 이어 듣기 plays: the last one heard (null when nothing was heard). */
    fun lastHeard(rows: List<Row>): Row? = rows.filter { it.lastReadAt != null }.maxByOrNull { it.lastReadAt!! }

    fun root(rows: List<Row>): List<Node> = buildList {
        lastHeard(rows)?.let { add(Node(RESUME, "▶ 이어 듣기", it.title, browsable = false, playable = true, artRowId = it.id)) }
        add(Node(LIBRARY, "📚 서재 오디오북", browsable = true, playable = false))
        add(Node(DOWNLOADS, "⬇️ 받은 오디오북", browsable = true, playable = false))
    }

    fun books(rows: List<Row>): List<Node> = recent(rows).map {
        Node(book(it.id), it.title, it.author, browsable = true, playable = false, artRowId = it.id)
    }

    /** Inside a book: ▶ 이어 듣기, then one entry per chapter. A blank title becomes its number. */
    fun chapters(rowId: String, titles: List<String>): List<Node> =
        listOf(Node(play(rowId), "▶ 이어 듣기", browsable = false, playable = true, artRowId = rowId)) +
            titles.mapIndexed { i, t -> Node(chapter(rowId, i), t.ifBlank { "${i + 1}" }, browsable = false, playable = true, artRowId = rowId) }

    /**
     * The search of the car: first the chapters of the loaded book ([current], with its [titles]) that hold
     * [query], then the books whose title or author holds it. Blank query: nothing. Case does not matter.
     */
    fun search(rows: List<Row>, current: Row?, titles: List<String>, query: String): List<Node> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val chapterHits = if (current == null) emptyList() else titles.mapIndexedNotNull { i, t ->
            if (t.contains(q, ignoreCase = true)) Node(chapter(current.id, i), t, current.title, browsable = false, playable = true, artRowId = current.id) else null
        }
        val bookHits = books(rows.filter { it.title.contains(q, ignoreCase = true) || it.author.orEmpty().contains(q, ignoreCase = true) })
        return chapterHits + bookHits
    }

    /** The titles to list for a book: its 장 when it has some, else its tracks. */
    fun chapterTitles(b: AudioBook): List<String> =
        if (b.chapters.isNotEmpty()) b.chapters.map { it.title } else b.tracks.map { it.title }
}
