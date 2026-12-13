package com.mylibrary.core.domain.model

/**
 * The bibliographic identity of a book, split the way libraries split it:
 *
 *  - a **[Work]** is the intellectual creation — "this novel", regardless of which file holds it.
 *  - an **[Edition]** is one publication of that work — this publisher, this year, this pagination.
 *  - an **[EditionFile]** is one concrete file (one row of the existing `books` table) carrying an
 *    edition's bytes.
 *
 * MyLibrary historically had a single flat [Book] row. The split matters for two features the flat
 * model cannot express: *progress across editions* (the same work read as a PDF and then as an
 * EPUB) and *duplicate merging* (two files that are the same edition of the same work). [Book]
 * stays the row identity; a Work/Edition is layered on top through `book_meta`, so nothing about
 * the existing library changes shape.
 *
 * Every extracted field carries its provenance and a confidence in 0..1, because metadata arrives
 * from extractors of very different reliability — a publisher's OPF declaration versus a guess
 * from a file name — and merging rules need to know which one is talking.
 */

/** Who made a work, and in what capacity. ComicInfo and OPF both distinguish these roles. */
enum class CreatorRole { AUTHOR, TRANSLATOR, EDITOR, ILLUSTRATOR, NARRATOR, PENCILLER, INKER, COLOURIST, OTHER }

/** A named contributor to a [Work], with the role they contributed in. */
data class Creator(
    val name: String,
    val role: CreatorRole = CreatorRole.AUTHOR,
)

/**
 * An external identifier for a work or edition: `ISBN13`, `ISBN10`, `OL` (Open Library),
 * `GOOGLE` (Google Books volume id), `DOI`, or a publisher's own scheme, kept verbatim.
 */
data class Identifier(val scheme: String, val value: String)

/** Where a field's value came from, and how much the merger should trust it. */
data class FieldProvenance(
    /** Extractor name, e.g. `opf`, `comicinfo`, `pdf-info`, `filename`, `openlibrary`, `onix`. */
    val source: String,
    /** 0f (a guess) .. 1f (publisher-declared). Coerced into range. */
    val confidence: Float,
) {
    init {
        require(confidence in 0f..1f) { "confidence must be in 0..1, was $confidence" }
    }

    companion object {
        /** A publisher/content-declared value: trust it over guesses. */
        fun declared(source: String) = FieldProvenance(source, 1f)

        /** A heuristic guess (file name, ONIX sidecar naming, …). */
        fun heuristic(source: String) = FieldProvenance(source, 0.4f)
    }
}

/**
 * A work: the abstract book. Created by merging the metadata several files/extractors report
 * about the same intellectual creation — see `MetadataMerge`.
 */
data class Work(
    val id: Long = NO_ID,
    val title: String,
    val titleProvenance: FieldProvenance = FieldProvenance.declared("embedded"),
    val creators: List<Creator> = emptyList(),
    /** Series title as declared (`ComicInfo.Series` / OPF `belongs-to-collection`), if any. */
    val series: String? = null,
    /** Position within [series]: volume/part number. `2.5` is legal (a `.5` volume). */
    val seriesIndex: Float? = null,
    /** BCP-47 language tag of the work, e.g. `ar`, `ar-EG`, `en`. */
    val language: String? = null,
    val subjects: List<String> = emptyList(),
    val identifiers: List<Identifier> = emptyList(),
) {
    /** The first author-role creator, for one-line displays. */
    val primaryAuthor: String?
        get() = creators.firstOrNull { it.role == CreatorRole.AUTHOR }?.name

    /** The ISBN-13 identifier, if any extractor or lookup supplied one. */
    val isbn13: String? get() = identifiers.firstOrNull { it.scheme == "ISBN13" }?.value

    /** An identifier by scheme, case-insensitively. */
    fun identifier(scheme: String): String? =
        identifiers.firstOrNull { it.scheme.equals(scheme, ignoreCase = true) }?.value

    companion object {
        const val NO_ID: Long = 0L
    }
}

/** One publication of a [Work]: publisher, year and pagination belong to the edition, not the work. */
data class Edition(
    val id: Long = NO_ID,
    val workId: Long? = null,
    val publisher: String? = null,
    val year: Int? = null,
    /** Page count for paged formats, chapter count for reflowable ones; `null` until opened. */
    val contentCount: Int? = null,
    /** BCP-47 tag when this edition is a translation (`ar` edition of an `en` work). */
    val editionLanguage: String? = null,
    val provenance: FieldProvenance = FieldProvenance.declared("embedded"),
) {
    companion object {
        const val NO_ID: Long = 0L
    }
}

/**
 * One file carrying an edition. [bookId] is the existing [Book] row — files are not copied, the
 * library still reads through the SAF grant the book row holds.
 */
data class EditionFile(
    val id: Long = NO_ID,
    val editionId: Long? = null,
    /** The work this file belongs to, once merged; `null` until metadata runs. */
    val workId: Long? = null,
    val bookId: Long,
    /** Streaming SHA-256 of the whole file, lowercase hex; `null` until fingerprinted. */
    val sha256: String? = null,
    /**
     * A cheap sample fingerprint for archives: a hash over the hashes of the first, middle and
     * last page entries, so two CBZ files can be recognised as the same edition without hashing
     * gigabytes. See `DuplicateDetection.cbzSampleFingerprint`.
     */
    val sampleFingerprint: String? = null,
    /** User-chosen charset override for text files, stored per file (see Phase-1 encoding fix). */
    val charsetOverride: String? = null,
) {
    companion object {
        const val NO_ID: Long = 0L
    }
}
