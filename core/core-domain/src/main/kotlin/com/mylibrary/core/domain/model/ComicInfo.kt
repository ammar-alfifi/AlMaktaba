package com.mylibrary.core.domain.model

import com.mylibrary.core.domain.knowledge.MetadataClaim

/**
 * The `ComicInfo.xml` metadata standard embedded in CBZ/CBR archives (PLAN Phase 1.2).
 *
 * This is the de-facto schema Komga/Kavita and comic managers write into archives: series and
 * volume, per-role credits (writer/penciller/inker/colourist/…), publisher, language and page
 * count. It is declared metadata — confidence 1.0 when the merger sees it — and it is what feeds
 * the [Work] model for comics: Series+Volume become the work's series fields.
 */
data class ComicInfo(
    val title: String? = null,
    val series: String? = null,
    val volume: Float? = null,
    val number: String? = null,
    val writers: List<String> = emptyList(),
    val pencillers: List<String> = emptyList(),
    val inkers: List<String> = emptyList(),
    val colourists: List<String> = emptyList(),
    val letterers: List<String> = emptyList(),
    val coverArtists: List<String> = emptyList(),
    val editors: List<String> = emptyList(),
    val translators: List<String> = emptyList(),
    val publisher: String? = null,
    val imprint: String? = null,
    val genre: List<String> = emptyList(),
    val summary: String? = null,
    /** ISO language code(s) as written, e.g. `ar`, `en`; kept verbatim (first wins when merging). */
    val languageIso: String? = null,
    val pageCount: Int? = null,
    val year: Int? = null,
    val month: Int? = null,
    val day: Int? = null,
    /** GTIN/ISBN/UPC as written in the archive. */
    val gtin: String? = null,
    /** Series grouping (`SeriesGroup`) used by some managers to file a run under one shelf. */
    val seriesGroup: String? = null,
    val web: String? = null,
    val ageRating: String? = null,
) {
    /** Display title: explicit Title, else `Series #number`, else Series, else null. */
    val displayTitle: String?
        get() = title?.takeIf { it.isNotBlank() }
            ?: series?.takeIf { it.isNotBlank() }?.let { s ->
                val num = number?.takeIf { it.isNotBlank() }
                if (num != null) "$s #$num" else s
            }

    /** All credited people by role, for the Work creators list. */
    val creators: List<Creator>
        get() = writers.map { Creator(it, CreatorRole.AUTHOR) } +
            pencillers.map { Creator(it, CreatorRole.PENCILLER) } +
            inkers.map { Creator(it, CreatorRole.INKER) } +
            colourists.map { Creator(it, CreatorRole.COLOURIST) } +
            letterers.map { Creator(it, CreatorRole.OTHER) } +
            coverArtists.map { Creator(it, CreatorRole.ILLUSTRATOR) } +
            editors.map { Creator(it, CreatorRole.EDITOR) } +
            translators.map { Creator(it, CreatorRole.TRANSLATOR) }

    /** This archive's claim, at declared confidence — the merger trusts it over guesses. */
    fun toMetadataClaim(): MetadataClaim = MetadataClaim(
        source = "comicinfo",
        confidence = 1f,
        title = displayTitle,
        creators = creators,
        series = series ?: seriesGroup,
        seriesIndex = volume,
        language = languageIso?.substringBefore(',')?.trim()?.takeIf { it.isNotEmpty() },
        subjects = genre,
        identifiers = gtin?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { listOf(Identifier("GTIN", it)) }
            .orEmpty(),
        publisher = publisher ?: imprint,
        year = year,
    )
}
