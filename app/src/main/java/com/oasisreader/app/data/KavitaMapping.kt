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

    /**
     * With a saved filter that is an Or, a name cannot be added to it (the statements are one flat
     * list): the search then looks in everything.
     */
    fun widensSearch(libraryIds: String?, q: String?, smart: KavitaFilter?): Boolean =
        MetaPick.parse(libraryIds)?.kind == MetaPick.Kind.FILTER && smart != null &&
            smart.combination != AND && !q.isNullOrBlank()

    private fun nameStatement(q: String?) =
        q?.trim()?.ifEmpty { null }?.let { KavitaStatement(MATCHES, FIELD_NAME, it) }

    /**
     * [libraryIds]: "3" or "3,5" (none: every library), or a [MetaPick.param]; [q]: part of a series
     * name; [smart]: the decoded saved filter when [libraryIds] names one.
     */
    fun filter(libraryIds: String?, q: String?, sort: String, smart: KavitaFilter? = null): KavitaFilter {
        val pick = MetaPick.parse(libraryIds)
        if (pick?.kind == MetaPick.Kind.FILTER && smart != null && !widensSearch(libraryIds, q, smart)) {
            val sorted = if (sort == SORT_OF_FILTER) smart.sortOptions else sort(sort)
            return smart.copy(statements = smart.statements + listOfNotNull(nameStatement(q)), sortOptions = sorted)
        }
        val inside = when {
            pick?.kind == MetaPick.Kind.COLLECTION -> KavitaStatement(EQUAL, FIELD_COLLECTIONS, pick.id.toString())
            pick != null -> null    // a saved filter that is not used here: everything
            else -> libraryIds?.ifBlank { null }?.let { KavitaStatement(CONTAINS, FIELD_LIBRARIES, it) }
        }
        return KavitaFilter(
            statements = listOfNotNull(inside, nameStatement(q)),
            sortOptions = if (sort == SORT_OF_FILTER) smart?.sortOptions ?: sort("name") else sort(sort),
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
