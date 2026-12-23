package com.oasisreader.app.data

import kotlinx.serialization.Serializable

/**
 * Kavita's API (checked against its source: release v0.9.1.4 and main 7fcf108): only the fields
 * used here. Strings and lists may be null or missing; unknown fields are ignored (Http.json).
 */
@Serializable
data class KavitaLibrary(val id: Int, val name: String? = null, val type: Int = 0, val coverImage: String? = null)

/**
 * What says whether something has a cover: the release (v0.9.1.4) names the picture's file
 * (coverImage), the development source says hasCoverImage instead. Asked with KavitaMapping.hasCover.
 */
interface KavitaCovered {
    val hasCoverImage: Boolean?
    val coverImage: String?
}

@Serializable
data class KavitaSeries(
    val id: Long,
    val name: String? = null,
    val libraryId: Int = 0,
    val created: String? = null,
    val lastChapterAdded: String? = null,
    val lastChapterAddedUtc: String? = null,
    override val hasCoverImage: Boolean? = null,
    override val coverImage: String? = null,
) : KavitaCovered

@Serializable
data class KavitaFile(
    val filePath: String? = null,
    val bytes: Long = 0,
    val format: Int = 2,            // 0 image · 1 archive · 2 unknown · 3 epub · 4 pdf
    val extension: String? = null,
)

@Serializable
data class KavitaPerson(val name: String? = null, val id: Int = 0)

@Serializable
data class KavitaTag(val title: String? = null, val id: Int = 0)

@Serializable
data class KavitaChapter(
    val id: Long,
    val range: String? = null,
    val minNumber: Double = 0.0,
    val maxNumber: Double = 0.0,
    val sortOrder: Double = 0.0,
    val pages: Int = 0,
    val isSpecial: Boolean = false,
    val title: String? = null,
    val titleName: String? = null,
    val summary: String? = null,
    val isbn: String? = null,
    val releaseDate: String? = null,
    val createdUtc: String? = null,
    val files: List<KavitaFile>? = null,
    val writers: List<KavitaPerson>? = null,
    val publishers: List<KavitaPerson>? = null,
    val genres: List<KavitaTag>? = null,
    val tags: List<KavitaTag>? = null,
    override val hasCoverImage: Boolean? = null,
    override val coverImage: String? = null,
) : KavitaCovered

@Serializable
data class KavitaVolume(
    val id: Long,
    val name: String? = null,
    val minNumber: Double = 0.0,
    val maxNumber: Double = 0.0,
    val chapters: List<KavitaChapter>? = null,
    override val hasCoverImage: Boolean? = null,
    override val coverImage: String? = null,
) : KavitaCovered

@Serializable
data class KavitaSeriesMetadata(
    val summary: String? = null,
    val genres: List<KavitaTag>? = null,
    val tags: List<KavitaTag>? = null,
    val writers: List<KavitaPerson>? = null,
    val publishers: List<KavitaPerson>? = null,
    val releaseYear: Int = 0,
    val publicationStatus: Int? = null,     // 0 ongoing · 1 hiatus · 2 completed · 3 cancelled · 4 ended
)

/** The response header "Pagination" of a paged list. */
@Serializable
data class KavitaPaging(val currentPage: Int = 1, val itemsPerPage: Int = 0, val totalItems: Int = 0, val totalPages: Int = 0)

// ── what is asked of /api/Series/all-v2 ─────────────────────────

@Serializable
data class KavitaStatement(val comparison: Int, val field: Int, val value: String)

@Serializable
data class KavitaSort(val sortField: Int, val isAscending: Boolean)

@Serializable
data class KavitaFilter(
    val statements: List<KavitaStatement>,
    val combination: Int = 1,       // and
    val sortOptions: KavitaSort,
    val limitTo: Int = 0,
)

/** The body of POST /api/Person/all (0.9.2: open to every account, unlike GET /api/Person/search). */
@Serializable
data class KavitaPersonFilter(
    val statements: List<KavitaStatement>,
    val combination: Int = 1,       // and
    val sortOptions: KavitaSort,
    val limitTo: Int = 0,
)

// ── smart filters and collections (131) ─────────────────────────

/** One of GET /api/Filter: [filter] is the encoded form; [entityType] 0 = Series (missing in older versions). */
@Serializable
data class KavitaSmartFilter(val id: Int, val name: String? = null, val filter: String? = null, val entityType: Int? = null)

@Serializable
data class KavitaCollection(val id: Int, val title: String? = null, val itemCount: Int? = null)

@Serializable
data class KavitaDecodeRequest(val encodedFilter: String)

/** POST /api/Filter/decode: the filter as it can be sent to all-v2. */
@Serializable
data class KavitaDecoded(
    val statements: List<KavitaStatement>? = null,
    val combination: Int = 1,
    val sortOptions: KavitaSort? = null,
    val limitTo: Int = 0,
)
