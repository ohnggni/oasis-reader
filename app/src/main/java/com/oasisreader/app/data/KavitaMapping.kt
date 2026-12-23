package com.oasisreader.app.data

import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Kavita's answers as the organized catalog shows them. No network here. */
object KavitaMapping {
    private const val CONTAINS = 5   // for the libraries
    private const val MATCHES = 7    // for a series name: v0.9.1.4 has no Contains there (only Equal, BeginsWith, EndsWith, Matches)
    private const val FIELD_NAME = 1
    private const val FIELD_LIBRARIES = 19

    /** Volume / chapter numbers Kavita uses for "none": loose chapters, a volume's own file, specials. */
    private const val NONE = -100_000.0
    private const val SPECIALS = 100_000.0

    /**
     * The catalog's sort names as Kavita's: added → CreatedDate, mtime (최근 업데이트) →
     * LastChapterAdded, name → SortName. The server sorts; nothing is sorted again here.
     */
    fun sort(sort: String): KavitaSort {
        val field = when {
            sort.startsWith("added") -> 2
            sort.startsWith("mtime") -> 4
            else -> 1
        }
        val ascending = if (field == 1) !sort.endsWith("_desc") else sort.endsWith("_asc")
        return KavitaSort(field, ascending)
    }

    private const val FIELD_COLLECTIONS = 7
    private const val EQUAL = 0
    private const val AND = 1

    /** The sort name that means: as the saved filter says (until the sort chip is used). */
    const val SORT_OF_FILTER = "filter"

    /** 138: the sort asked for. The chip's value ([api]) always, except 필터 순서 chosen with a saved filter. */
    fun sortFor(kind: MetaPick.Kind?, filterSort: Boolean, api: String): String =
        if (kind == MetaPick.Kind.FILTER && filterSort) SORT_OF_FILTER else api

    /** The Series filters of GET /api/Filter (a missing entityType is an older version's: Series). */
    fun smartFilters(list: List<KavitaSmartFilter>): List<MetaPick> =
        list.filter { (it.entityType ?: 0) == 0 && !it.filter.isNullOrBlank() }
            .map { MetaPick(MetaPick.Kind.FILTER, it.id, it.name?.ifBlank { null } ?: "#${it.id}") }

    /** The collections with something in them (the count may be missing: kept). */
    fun collections(list: List<KavitaCollection>): List<MetaPick> =
        list.filter { it.itemCount != 0 }
            .map { MetaPick(MetaPick.Kind.COLLECTION, it.id, it.title?.ifBlank { null } ?: "#${it.id}") }

    /** A decoded saved filter as the body of all-v2 (no sort in it: Kavita's own, name). */
    fun decoded(d: KavitaDecoded) = KavitaFilter(
        statements = d.statements.orEmpty(), combination = d.combination,
        sortOptions = d.sortOptions ?: KavitaSort(FIELD_NAME, true), limitTo = d.limitTo,
    )

    private const val FIELD_SUMMARY = 0
    private const val FIELD_TAGS = 6
    private const val FIELD_PUBLISHER = 10
    private const val FIELD_WRITERS = 17
    private const val FIELD_GENRES = 18

    private const val PERSON_NAME = 2
    private const val PERSON_SORT_NAME = 1

    /** Persons whose name contains [name] (POST /api/Person/all, which every account may ask). */
    fun personNameFilter(name: String) = KavitaPersonFilter(
        statements = listOf(KavitaStatement(MATCHES, PERSON_NAME, name.trim())),
        sortOptions = KavitaSort(PERSON_SORT_NAME, true),
    )

    /** Where a search looks (134): the keys the screen keeps. */
    const val BY_TITLE = "title"
    const val BY_SUMMARY = "summary"
    const val BY_GENRE = "genre"
    const val BY_TAG = "tag"
    const val BY_WRITER = "writer"

    /** The numbers of the names that contain [q] (not asking upper or lower case), in the list's order. */
    fun matchIds(names: List<MetaName>, q: String): List<Int> {
        val t = q.trim()
        if (t.isEmpty()) return emptyList()
        return names.filter { it.name.contains(t, ignoreCase = true) }.map { it.id }.distinct()
    }

    /** What a search says to the server: [ids] are the numbers [matchIds] (or a person search) found. Null: nothing matches. */
    fun searchStatement(field: String?, q: String, ids: List<Int>): KavitaStatement? {
        val t = q.trim().ifEmpty { return null }
        fun ofIds(f: Int) = ids.ifEmpty { null }?.let { KavitaStatement(CONTAINS, f, it.joinToString(",")) }
        return when (field) {
            BY_SUMMARY -> KavitaStatement(MATCHES, FIELD_SUMMARY, t)
            BY_GENRE -> ofIds(FIELD_GENRES)
            BY_TAG -> ofIds(FIELD_TAGS)
            BY_WRITER -> ofIds(FIELD_WRITERS)
            else -> KavitaStatement(MATCHES, FIELD_NAME, t)
        }
    }

    fun noMatch(field: String?): String = when (field) {
        BY_GENRE -> "맞는 장르가 없습니다"
        BY_TAG -> "맞는 태그가 없습니다"
        BY_WRITER -> "맞는 작가가 없습니다"
        else -> "맞는 것이 없습니다"
    }

    /** The "what is asked for" of a list: the numbers of the names a series shares (134), or a collection. */
    private fun pickStatement(p: MetaPick?): KavitaStatement? = when (p?.kind) {
        MetaPick.Kind.COLLECTION -> KavitaStatement(EQUAL, FIELD_COLLECTIONS, p.id.toString())
        MetaPick.Kind.WRITER -> KavitaStatement(CONTAINS, FIELD_WRITERS, p.id.toString())
        MetaPick.Kind.PUBLISHER -> KavitaStatement(CONTAINS, FIELD_PUBLISHER, p.id.toString())
        MetaPick.Kind.GENRE -> KavitaStatement(CONTAINS, FIELD_GENRES, p.id.toString())
        MetaPick.Kind.TAG -> KavitaStatement(CONTAINS, FIELD_TAGS, p.id.toString())
        else -> null
    }

    private fun widens(pick: MetaPick?, smart: KavitaFilter?, searching: Boolean): Boolean = searching && (
        pick?.kind == MetaPick.Kind.ONDECK ||
            pick?.kind == MetaPick.Kind.FILTER && smart != null && smart.combination != AND
        )

    /**
     * A search that cannot be added to the list chosen looks in everything: a saved filter that is
     * an Or (its statements are one flat list) and 이어 보기 (the server takes no conditions there).
     */
    fun widensSearch(scope: String?, q: String?, smart: KavitaFilter?): Boolean =
        widens(MetaPick.parse(scope), smart, !q.isNullOrBlank())

    /** An Or filter is used whole: the libraries chosen beside it are let go (the screen says so). */
    fun letsGoLibraries(scope: String?, q: String?, smart: KavitaFilter?): Boolean =
        MetaPick.parse(scope)?.kind == MetaPick.Kind.FILTER && smart != null && smart.combination != AND &&
            q.isNullOrBlank() && MetaPick.libsOf(scope) != null

    private fun nameStatement(q: String?) =
        q?.trim()?.ifEmpty { null }?.let { KavitaStatement(MATCHES, FIELD_NAME, it) }

    /**
     * [scope]: the libraries ("3" or "3,5"; none: every library), or a [MetaPick.scope] — the choice with
     * the libraries it lies over; [q]: part of a series name, or [search] when it was made already;
     * [smart]: the decoded saved filter when [scope] names one.
     */
    fun filter(
        scope: String?, q: String?, sort: String, smart: KavitaFilter? = null, search: KavitaStatement? = nameStatement(q),
    ): KavitaFilter {
        val pick = MetaPick.parse(scope)
        val libs = MetaPick.libsOf(scope)?.let { KavitaStatement(CONTAINS, FIELD_LIBRARIES, it) }
        val widened = widens(pick, smart, search != null)
        if (pick?.kind == MetaPick.Kind.FILTER && smart != null && !widened) {
            val sorted = if (sort == SORT_OF_FILTER) smart.sortOptions else sort(sort)
            val more = if (smart.combination == AND) listOfNotNull(libs, search) else emptyList()
            return smart.copy(statements = smart.statements + more, sortOptions = sorted)
        }
        return KavitaFilter(
            statements = listOfNotNull(pickStatement(pick), libs, search),
            sortOptions = if (sort == SORT_OF_FILTER) smart?.sortOptions ?: sort("name") else sort(sort),
        )
    }

    /** The libraries of a [scope] as numbers. */
    fun libraryNumbers(scope: String?): List<Int> =
        MetaPick.libsOf(scope)?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()

    /** 133: 이어 보기 asks one library (0: all); with several, all are asked and the series of the others dropped. */
    fun onDeckLibrary(scope: String?): Int = libraryNumbers(scope).singleOrNull() ?: 0

    fun onDeckKeep(scope: String?, items: List<KavitaSeries>): List<KavitaSeries> {
        val libs = libraryNumbers(scope)
        return if (libs.size > 1) items.filter { it.libraryId in libs } else items
    }

    /** The publication status in words (a missing one: none). */
    fun status(code: Int?): String? = when (code) {
        0 -> "연재 중"; 1 -> "휴재"; 2, 4 -> "완결"; 3 -> "중단"; else -> null
    }

    private val TAGS = Regex("<[^>]*>")
    private val BREAK = Regex("(?i)<br\\s*/?>|</p>")

    /** A summary Kavita keeps as html, as plain text. */
    fun plain(html: String): String =
        html.replace(BREAK, "\n").replace(TAGS, "").replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("\\n{3,}"), "\n\n").trim()

    /** What a series' metadata says, for its card. */
    fun info(m: KavitaSeriesMetadata): MetaSeriesInfo {
        fun p(l: List<KavitaPerson>?) = l.orEmpty().mapNotNull { x -> x.name?.trim()?.ifEmpty { null }?.let { MetaName(x.id, it) } }.distinctBy { it.id to it.name }
        fun t(l: List<KavitaTag>?) = l.orEmpty().mapNotNull { x -> x.title?.trim()?.ifEmpty { null }?.let { MetaName(x.id, it) } }.distinctBy { it.id to it.name }
        return MetaSeriesInfo(
            summary = m.summary?.let(::plain)?.ifEmpty { null }, writers = p(m.writers), publishers = p(m.publishers),
            genres = t(m.genres), tags = t(m.tags), year = m.releaseYear.takeIf { it > 0 }, status = status(m.publicationStatus),
        )
    }

    fun paging(header: String?): KavitaPaging? =
        header?.let { runCatching { Http.json.decodeFromString(KavitaPaging.serializer(), it) }.getOrNull() }

    /** One page of series; without the header, a full page means there may be more. */
    fun page(base: String, items: List<KavitaSeries>, header: String?, page: Int, size: Int): MetaPage<MetaSeries> {
        val p = paging(header)
        return MetaPage(
            items = items.map { series(base, it) }, page = page, limit = size,
            hasMore = if (p != null) p.currentPage < p.totalPages else items.size >= size,
            total = p?.totalItems,
        )
    }

    /** The version answer: a JSON string, or plain text. */
    fun version(body: String): String =
        (runCatching { Http.json.parseToJsonElement(body) }.getOrNull() as? JsonPrimitive)?.content ?: body.trim()

    fun hasCover(of: KavitaCovered): Boolean = of.hasCoverImage == true || !of.coverImage.isNullOrBlank()

    // An older Kavita's ImageController knows the user only by the apiKey in the address, so every
    // picture address carries it, as the mark; Kavita.reveal puts the key in when the picture is asked for.
    private fun image(base: String, what: String, name: String, id: Long) =
        "${base.trimEnd('/')}/api/Image/$what?$name=$id&apiKey=${Kavita.KEY_MARK}"

    fun seriesCover(base: String, id: Long) = image(base, "series-cover", "seriesId", id)
    fun volumeCover(base: String, id: Long) = image(base, "volume-cover", "volumeId", id)
    fun chapterCover(base: String, id: Long) = image(base, "chapter-cover", "chapterId", id)
    fun libraryCover(base: String, id: Int) = image(base, "library-cover", "libraryId", id.toLong())
    fun collectionCover(base: String, id: Int) = image(base, "collection-cover", "collectionTagId", id.toLong())

    fun downloadPath(chapterId: Long) = "/api/Download/chapter?chapterId=$chapterId"

    /** "2026-11-01T10:00:00.1234567" (no zone) → an instant; the empty date 0001-01-01 → null. */
    fun instant(s: String?): String? {
        if (s.isNullOrBlank()) return null
        val t = runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(s).toInstant(ZoneOffset.UTC) }.getOrNull()
            ?: return null
        return t.takeIf { it.atOffset(ZoneOffset.UTC).year > 1 }?.toString()
    }

    fun library(l: KavitaLibrary) = MetaLibrary(l.id, l.name?.ifBlank { null } ?: "#${l.id}")

    /** How many volumes a series has is not in the list (-1: not shown). */
    fun series(base: String, s: KavitaSeries) = MetaSeries(
        libraryId = s.libraryId,
        seriesName = s.name?.ifBlank { null } ?: "#${s.id}",
        bookCount = -1,
        latestMtime = instant(s.lastChapterAddedUtc) ?: instant(s.lastChapterAdded),
        firstMtime = instant(s.created),
        // asked for too when the server does not say: without a picture there it stays the colour box
        // always asked, as Kavita's own OPDS does: a just-added series has no cover file named yet
        // (Kavita makes covers a little after the scan); with none the server answers 404 and the tile
        // draws its title cover
        coverUrl = seriesCover(base, s.id),
        seriesId = s.id,
    )

    private fun number(n: Double) = if (n == Math.floor(n)) n.toLong().toString() else n.toString()
    private fun span(min: Double, max: Double) = number(min) + (if (max > min) "-" + number(max) else "")

    private fun names(l: List<KavitaPerson>?) = l.orEmpty().mapNotNull { it.name?.trim()?.ifEmpty { null } }.distinct()
    private fun titles(l: List<KavitaTag>?) = l.orEmpty().mapNotNull { it.title?.trim()?.ifEmpty { null } }.distinct()

    /** A book's name: its own title for specials, else the series with its 권 / 화. */
    fun name(series: String, v: KavitaVolume, c: KavitaChapter): String {
        val own = c.titleName?.trim()?.ifEmpty { null }
        if (c.isSpecial || v.minNumber == SPECIALS) {
            return own ?: c.title?.trim()?.ifEmpty { null } ?: c.range?.trim()?.ifEmpty { null } ?: series
        }
        val volume = if (v.minNumber == NONE) null else span(v.minNumber, v.maxNumber) + "권"
        val chapter = if (c.minNumber == NONE) null else span(c.minNumber, c.maxNumber) + "화"
        // a volume that is one e-book: its title says it all (a comic's keeps the series and 권 too)
        if (chapter == null && own != null && format(c.files) in setOf("epub", "pdf")) return own
        val numbered = listOfNotNull(series, volume, chapter).joinToString(" ")
        return if (own != null) "$numbered · $own" else numbered
    }

    /** The file kind in the catalog's words; "묶음" (several files in one chapter) cannot be read. */
    fun format(files: List<KavitaFile>?): String? {
        val l = files.orEmpty()
        val first = l.firstOrNull() ?: return null
        if (l.all { it.format == 0 }) return "zip"      // pictures: the download zips them
        if (l.size > 1) return "묶음"
        val ext = (first.extension?.ifBlank { null } ?: first.filePath?.substringAfterLast('.', ""))
            ?.trim()?.removePrefix(".")?.lowercase()?.ifEmpty { null }
        return when (first.format) {
            3 -> "epub"
            4 -> "pdf"
            1 -> ext ?: "cbz"
            else -> ext
        }
    }

    private fun book(
        base: String, seriesName: String, seriesId: Long, libraryId: Int, v: KavitaVolume, c: KavitaChapter, m: KavitaSeriesMetadata?,
    ): MetaBook {
        val cover = when {
            c.minNumber != NONE && hasCover(c) -> chapterCover(base, c.id)
            v.minNumber != NONE && v.minNumber != SPECIALS && hasCover(v) -> volumeCover(base, v.id)
            hasCover(c) -> chapterCover(base, c.id)
            else -> seriesCover(base, seriesId)
        }
        val files = c.files.orEmpty()
        val released = instant(c.releaseDate)?.take(10)
        return MetaBook(
            id = c.id,
            displayTitle = name(seriesName, v, c),
            seriesName = seriesName,
            author = names(c.writers).ifEmpty { names(m?.writers) }.joinToString(", ").ifEmpty { null },
            libraryId = libraryId,
            fileName = files.singleOrNull()?.filePath?.substringAfterLast('/')?.substringAfterLast('\\')?.ifEmpty { null },
            fileFormat = format(files),
            fileSize = files.sumOf { it.bytes },
            totalPages = c.pages,
            fileMtime = instant(c.createdUtc),
            downloadPath = downloadPath(c.id),
            coverUrl = cover,
            summary = c.summary?.trim()?.ifEmpty { null } ?: m?.summary?.trim()?.ifEmpty { null },
            publisher = names(c.publishers).ifEmpty { names(m?.publishers) }.joinToString(", ").ifEmpty { null },
            isbn = c.isbn?.trim()?.ifEmpty { null },
            tags = titles(c.tags).ifEmpty { titles(m?.tags) },
            categories = titles(c.genres).ifEmpty { titles(m?.genres) },
            publishedDate = released ?: m?.releaseYear?.takeIf { it > 0 }?.toString(),
            seriesId = seriesId,
        )
    }

    /**
     * The books (chapters) of a series in reading order, as Kavita lists them: numbered volumes,
     * then loose chapters, then specials. [m] fills what a chapter does not say itself.
     */
    fun books(
        base: String, seriesName: String, seriesId: Long, libraryId: Int, volumes: List<KavitaVolume>, m: KavitaSeriesMetadata?,
    ): List<MetaBook> =
        volumes.flatMap { v -> v.chapters.orEmpty().map { v to it } }
            .sortedWith(
                compareBy<Pair<KavitaVolume, KavitaChapter>> { (v, c) ->
                    if (c.isSpecial || v.minNumber == SPECIALS) 2 else if (v.minNumber == NONE) 1 else 0
                }.thenBy { it.first.minNumber }.thenBy { it.second.sortOrder }.thenBy { it.second.minNumber },
            )
            .distinctBy { it.second.id }
            .map { (v, c) -> book(base, seriesName, seriesId, libraryId, v, c, m) }
}
