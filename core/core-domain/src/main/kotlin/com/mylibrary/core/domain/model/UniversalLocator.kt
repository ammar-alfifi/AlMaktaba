package com.mylibrary.core.domain.model

import com.mylibrary.core.common.ArabicText

/** The anchor grammar a [UniversalLocator] uses. Exactly one kind is meaningful per anchor. */
enum class LocatorKind {
    /** EPUB CFI (canonical fragment identifier), e.g. `epubcfi(/6/14!/4/2:3)`. */
    CFI,

    /** PDF page plus a rectangle in page-relative 0..1 coordinates: `page=12&x=..&y=..&w=..&h=..`. */
    PDF_PAGE_RECT,

    /** Reflowable chapter plus character offset: `chapter=3&offset=450`. */
    CHAPTER_CHAR,

    /** A bare fraction of the whole work, 0..1: the fallback every format can express. */
    PERCENT,

    /** Comic page plus bubble id: `page=7&bubble=3`. */
    CBZ_PAGE_BUBBLE,
}

/**
 * The one locator every feature (progress, bookmarks, highlights, flashcards, sync) is stored
 * against — see PLAN §1.4.
 *
 * It is deliberately *edition-relative*: [anchor] only makes sense inside [editionId]'s file.
 * Moving a position between two editions of the same work (a PDF and an EPUB) is done by matching
 * [paragraphFingerprint] — the normalised-text hash of the paragraph at the anchor — against the
 * other edition's paragraphs, falling back to [percent]. That is what "reading position across
 * editions" means mechanically, and why the fingerprint rides along with every locator even when
 * the anchor alone would suffice today.
 */
data class UniversalLocator(
    val workId: Long,
    val editionId: Long? = null,
    val kind: LocatorKind,
    /** Kind-specific anchor payload; see [LocatorKind] for each grammar. */
    val anchor: String,
    /** SHA-256 of the normalised paragraph text at the anchor, for cross-edition transfer. */
    val paragraphFingerprint: String? = null,
    /** Whole-work fraction 0..1, when known. Always present for sync fallbacks (KOReader). */
    val percent: Float? = null,
) {
    /**
     * Compact '|'-joined encoding for storage/transmission.
     *
     * Format: `1|<workId>|<editionId or ->|<kind>|<percent or ->|<fingerprint or ->|<anchor>`.
     * The anchor is last and may itself contain '|', so parsing splits into at most 7 fields.
     * The leading `1` versions the grammar.
     */
    fun encoded(): String = listOf(
        FORMAT_VERSION,
        workId.toString(),
        editionId?.toString() ?: ABSENT,
        kind.name,
        percent?.toString() ?: ABSENT,
        paragraphFingerprint ?: ABSENT,
        anchor,
    ).joinToString(SEPARATOR)

    companion object {
        private const val FORMAT_VERSION = "1"
        private const val SEPARATOR = "|"
        private const val ABSENT = "-"

        /** Reverses [encoded]; `null` for anything malformed (degrade to a fresh position). */
        fun parse(encoded: String): UniversalLocator? {
            val parts = encoded.split(SEPARATOR, limit = 7)
            if (parts.size != 7 || parts[0] != FORMAT_VERSION) return null
            val workId = parts[1].toLongOrNull() ?: return null
            val editionId = if (parts[2] == ABSENT) null else parts[2].toLongOrNull() ?: return null
            val kind = LocatorKind.entries.firstOrNull { it.name == parts[3] } ?: return null
            val percent = if (parts[4] == ABSENT) null else parts[4].toFloatOrNull() ?: return null
            val fingerprint = parts[5].takeIf { it != ABSENT }
            return UniversalLocator(
                workId = workId,
                editionId = editionId,
                kind = kind,
                anchor = parts[6],
                paragraphFingerprint = fingerprint,
                percent = percent?.coerceIn(0f, 1f),
            )
        }

        /**
         * Builds a universal locator from the reader's native [ReadingLocator] for [bookId].
         *
         * [paragraphText] is the text of the paragraph/page at the anchor when the caller has it
         * handy; when present it is fingerprinted so the position can survive an edition change.
         * [workId] defaults to the book id: until works are merged across files, a book *is* its
         * own work, which keeps legacy positions valid.
         */
        fun fromReadingLocator(
            bookId: Long,
            locator: ReadingLocator,
            percent: Float? = null,
            paragraphText: String? = null,
            workId: Long = bookId,
            editionId: Long? = null,
            bubbleId: Int? = null,
        ): UniversalLocator {
            val fingerprint = paragraphText?.takeIf { it.isNotBlank() }
                ?.let(ArabicText::paragraphFingerprint)
            return when (locator) {
                is ReadingLocator.Paged -> {
                    val kind = if (bubbleId != null) LocatorKind.CBZ_PAGE_BUBBLE else LocatorKind.PDF_PAGE_RECT
                    val anchor = if (bubbleId != null) {
                        "page=${locator.pageIndex}&bubble=$bubbleId"
                    } else {
                        "page=${locator.pageIndex}"
                    }
                    UniversalLocator(workId, editionId, kind, anchor, fingerprint, percent)
                }
                is ReadingLocator.Reflowable -> UniversalLocator(
                    workId = workId,
                    editionId = editionId,
                    kind = LocatorKind.CHAPTER_CHAR,
                    anchor = "chapter=${locator.chapterIndex}&offset=${locator.charOffset}",
                    paragraphFingerprint = fingerprint,
                    percent = percent,
                )
            }
        }

        /** A percent-only locator: the form every other reader (KOReader included) can consume. */
        fun percentOnly(workId: Long, percent: Float, editionId: Long? = null): UniversalLocator =
            UniversalLocator(
                workId = workId,
                editionId = editionId,
                kind = LocatorKind.PERCENT,
                anchor = percent.coerceIn(0f, 1f).toString(),
                percent = percent.coerceIn(0f, 1f),
            )
    }
}
