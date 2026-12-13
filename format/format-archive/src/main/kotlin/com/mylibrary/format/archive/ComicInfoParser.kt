package com.mylibrary.format.archive

import com.mylibrary.core.domain.model.ComicInfo
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser

/**
 * Parses `ComicInfo.xml` (the CBZ/CBR metadata standard) out of an archive entry.
 *
 * Tolerant by design, because archives in the wild are written by a dozen tools: unknown elements
 * are ignored, missing elements are null, list fields split on commas, and a malformed document
 * yields `null` rather than failing the whole archive open — the pages are still perfectly
 * readable without their metadata.
 */
internal object ComicInfoParser {

    /** Cap on the ComicInfo entry size we are willing to parse (real files are a few KB). */
    const val MAX_BYTES: Int = 1024 * 1024

    fun parse(bytes: ByteArray): ComicInfo? {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        return runCatching {
            val doc: Document = Jsoup.parse(String(bytes, Charsets.UTF_8), "", Parser.xmlParser())
            doc.selectFirst("ComicInfo")?.let { root ->
                fun text(tag: String): String? =
                    root.selectFirst(tag)?.text()?.trim()?.takeIf { it.isNotEmpty() }

                fun list(tag: String): List<String> =
                    text(tag)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
                        ?: emptyList()

                ComicInfo(
                    title = text("Title"),
                    series = text("Series"),
                    volume = text("Volume")?.toFloatOrNull(),
                    number = text("Number"),
                    writers = list("Writer"),
                    pencillers = list("Penciller"),
                    inkers = list("Inker"),
                    colourists = list("Colorist"),
                    letterers = list("Letterer"),
                    coverArtists = list("CoverArtist"),
                    editors = list("Editor"),
                    translators = list("Translator"),
                    publisher = text("Publisher"),
                    imprint = text("Imprint"),
                    genre = list("Genre"),
                    summary = text("Summary"),
                    languageIso = text("LanguageISO"),
                    pageCount = text("PageCount")?.toIntOrNull(),
                    year = text("Year")?.toIntOrNull(),
                    month = text("Month")?.toIntOrNull(),
                    day = text("Day")?.toIntOrNull(),
                    gtin = text("GTIN"),
                    seriesGroup = text("SeriesGroup"),
                    web = text("Web"),
                    ageRating = text("AgeRating"),
                )
            }
        }.getOrNull()
    }

    /** Entry-name test: last path segment equals `ComicInfo.xml`, any case, any directory. */
    fun isComicInfoEntry(name: String): Boolean =
        name.substringAfterLast('/').substringAfterLast('\\')
            .equals("ComicInfo.xml", ignoreCase = true)
}
