package com.mylibrary.core.domain.knowledge

import com.mylibrary.core.domain.model.BookFormat
import com.mylibrary.core.domain.model.Creator
import com.mylibrary.core.domain.model.CreatorRole
import com.mylibrary.core.domain.model.FieldProvenance
import com.mylibrary.core.domain.model.Identifier
import com.mylibrary.core.domain.model.Work

/**
 * One extractor's claim about a work's metadata, before merging.
 *
 * Confidence is assigned by the extractor kind: publisher-declared (OPF, ComicInfo, PDF Info)
 * outranks filename guesses and sidecars (PLAN §2.2: `provenance + confidence` on every field).
 */
data class MetadataClaim(
    val source: String,
    val confidence: Float,
    val title: String? = null,
    val creators: List<Creator> = emptyList(),
    val series: String? = null,
    val seriesIndex: Float? = null,
    val language: String? = null,
    val subjects: List<String> = emptyList(),
    val identifiers: List<Identifier> = emptyList(),
    val publisher: String? = null,
    val year: Int? = null,
)

/** The result of merging claims: the work, plus the edition-level leftovers the work cannot hold. */
data class MetadataMergeResult(
    val work: Work,
    val publisher: String?,
    val year: Int?,
)

/**
 * Merging claims into one [Work] (PLAN §2.2 "المحركات تعبّئ Edition، وتُدمج في Work").
 *
 * Rules: highest-confidence non-blank wins per field; creators are taken whole from the most
 * confident claim that declares any (see below); identifiers union by (scheme, value). Ties keep the
 * earlier claim — extractors are passed in trust order (embedded document metadata first).
 */
object MetadataMerge {

    fun merge(claims: List<MetadataClaim>): MetadataMergeResult {
        require(claims.isNotEmpty()) { "at least one metadata claim is required" }
        val byConfidenceDesc = claims.sortedByDescending { it.confidence }

        fun <T> best(pick: (MetadataClaim) -> T?): T? =
            byConfidenceDesc.firstOrNull { pick(it) != null }?.let(pick)

        val titleClaim = byConfidenceDesc.firstOrNull { !it.title.isNullOrBlank() }
        // Creators come from the single most confident claim that declares any: contributor
        // lists are complete-or-absent per extractor, and unioning across extractors would put
        // a filename-guess author next to the real one. Within that claim, dedupe by person.
        val creatorClaim = byConfidenceDesc.firstOrNull { it.creators.isNotEmpty() }
        val creators = LinkedHashMap<Pair<String, CreatorRole>, Creator>()
        creatorClaim?.creators?.forEach { creator ->
            if (creator.name.isNotBlank()) {
                creators.putIfAbsent(creator.name.lowercase() to creator.role, creator)
            }
        }
        val identifiers = claims.flatMap { it.identifiers }
            .distinctBy { it.scheme.uppercase() to it.value }
        val subjects = claims.flatMap { it.subjects }
            .map { it.trim() }.filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }

        val work = Work(
            title = titleClaim?.title?.trim().orEmpty(),
            titleProvenance = titleClaim?.let {
                FieldProvenance(it.source, it.confidence.coerceIn(0f, 1f))
            } ?: FieldProvenance.heuristic("none"),
            creators = creators.values.toList(),
            series = best { it.series?.takeIf(String::isNotBlank) },
            seriesIndex = best { it.seriesIndex },
            language = best { it.language?.takeIf(String::isNotBlank) },
            subjects = subjects,
            identifiers = identifiers,
        )
        return MetadataMergeResult(
            work = work,
            publisher = best { it.publisher?.takeIf(String::isNotBlank) },
            year = best { it.year },
        )
    }

    /**
     * Guesses title/author from a bare file name for text files, which carry no metadata block.
     *
     * Patterns, in order:
     *  - `[المؤلف] العنوان` / `[Author] Title` → bracketed author first.
     *  - `العنوان - المؤلف` / `Title - Author` → the commonest Arabic library convention.
     *  - `العنوان_المؤلف` is *not* split (underscores are usually title words), it becomes the title.
     *  - otherwise the whole stem (extension stripped) is the title.
     *
     * Confidence is heuristic (0.4): a filename guess must never outvote declared metadata.
     */
    fun fromFileName(fileName: String): MetadataClaim {
        val stem = fileName.substringAfterLast('/').substringBeforeLast('.', fileName)
            .replace('_', ' ').trim()
        val bracketed = Regex("^\\[([^\\]]+)\\]\\s*(.+)").matchEntire(stem)
        if (bracketed != null) {
            return MetadataClaim(
                source = "filename", confidence = 0.4f,
                title = bracketed.groupValues[2].trim(),
                creators = listOf(Creator(bracketed.groupValues[1].trim())),
            )
        }
        val dashParts = stem.split(" - ").map { it.trim() }.filter { it.isNotEmpty() }
        if (dashParts.size == 2) {
            return MetadataClaim(
                source = "filename", confidence = 0.4f,
                title = dashParts[0],
                creators = listOf(Creator(dashParts[1])),
            )
        }
        return MetadataClaim(source = "filename", confidence = 0.4f, title = stem)
    }

    /** TXT first-lines claim: lines beginning `المؤلف:` / `Author:` / `تأليف:`. */
    fun fromTextHeader(text: String): MetadataClaim? {
        val authorLine = text.lineSequence()
            .map { it.trim() }
            .firstOrNull { line ->
                AUTHOR_PREFIXES.any { line.startsWith(it, ignoreCase = true) }
            }
            ?: return null
        val prefix = AUTHOR_PREFIXES.first { authorLine.startsWith(it, ignoreCase = true) }
        val author = authorLine.removePrefix(prefix).trim(':', '：', ' ', '\t')
        if (author.isEmpty()) return null
        return MetadataClaim(
            source = "txt-header", confidence = 0.6f,
            creators = listOf(Creator(author, CreatorRole.AUTHOR)),
        )
    }

    private val AUTHOR_PREFIXES = listOf("المؤلف", "المولف", "تأليف", "تاليف", "Author", "By")

    /**
     * Builds the claim an imported [com.mylibrary.core.domain.model.Book] starts from: embedded
     * metadata when the engine reported it, else the file-name guess. The import pipeline passes
     * the format engine's [com.mylibrary.core.domain.model.DocumentMetadata] as a declared claim
     * and this only fills the gaps.
     */
    fun claimFor(format: BookFormat, fileName: String, declared: MetadataClaim?): MetadataClaim =
        declared ?: fromFileName(fileName)
}
