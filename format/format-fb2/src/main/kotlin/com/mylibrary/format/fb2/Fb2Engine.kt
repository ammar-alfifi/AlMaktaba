package com.mylibrary.format.fb2

import com.mylibrary.core.common.AppError
import com.mylibrary.core.common.AppResult
import com.mylibrary.core.domain.engine.DocumentEngine
import com.mylibrary.core.domain.engine.DocumentSource
import com.mylibrary.core.domain.engine.OpenDocument
import com.mylibrary.core.domain.model.BookFormat
import com.mylibrary.core.domain.model.DocumentMetadata
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.IOException
import java.util.Base64
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

/**
 * Decodes FictionBook 2.0 (`.fb2`) and its zipped form (`.fb2.zip`).
 *
 * An FB2 file is one XML document: a `<description>` carrying the metadata, one or more `<body>`
 * elements whose nested `<section>`s are the chapters, and `<binary>` elements holding images —
 * the cover among them — as base64. This engine reads the whole file once, parses it with jsoup's
 * XML parser, and hands the reader a [SimpleReflowableDocument] over the resulting chapters: just
 * as with a plain-text book, nothing is left to fail lazily afterwards.
 *
 * ## Chapters
 *
 * Sections are walked depth-first. A section's own chapter is built from its direct `<p>` and
 * `<subtitle>` children and is emitted when it has a `<title>` or any of that content; nested
 * sections then become chapters of their own, immediately after their parent. A section that is
 * only a wrapper around sub-sections therefore contributes no empty chapter of its own. Inline
 * markup maps onto the reader's small HTML subset (`emphasis` → `<em>`, `strong`, `strikethrough`,
 * `subtitle` → `<h2>`, a note link → `<sup><a>`); `<image>` references are skipped because FB2
 * images live in `<binary>` elements and are not resolved as chapter resources. When a book has
 * several bodies the first one containing sections is the readable book (earlier bodies are
 * typically a title page or a standalone annotation); a body with no sections at all degrades to a
 * single chapter of its paragraph text.
 *
 * ## Metadata and cover
 *
 * Title, authors, language and publisher come from `description/title-info` (publisher from
 * `publish-info` when it is not repeated in title-info). [DocumentMetadata] has no series field,
 * so the sequence is folded into the description: the annotation text when the book has one,
 * otherwise `Series: <name> <number>`. The cover is the `<binary>` whose `id` starts with
 * "cover", else the first decodable binary; an undecodable binary is skipped rather than failing
 * a book whose text is perfectly readable.
 *
 * The engine itself holds no state and is safe to share: every call to [open] returns an
 * independent document.
 */
class Fb2Engine : DocumentEngine {

    override fun supports(format: BookFormat): Boolean = format == BookFormat.FB2

    /**
     * Opens an FB2 or FB2.zip [source].
     *
     * [password] is ignored: FictionBook has no encrypted variant.
     *
     * Nothing thrown here escapes — the file is whatever the user picked from anywhere, so every
     * failure mode becomes an [AppError] the UI can explain: an unreadable stream is
     * [AppError.FileAccess], a zip with no `.fb2` entry or unparseable XML is
     * [AppError.CorruptDocument], and a book with no recoverable text is [AppError.EmptyDocument].
     * Cancellation is the one exception, because it is control flow rather than a failure.
     */
    override suspend fun open(source: DocumentSource, password: String?): AppResult<OpenDocument> =
        withContext(Dispatchers.IO) {
            if (!supports(source.format)) {
                return@withContext AppResult.Failure(
                    AppError.UnsupportedFormat(
                        mimeType = source.mimeType,
                        extension = source.displayName
                            .substringAfterLast('.', missingDelimiterValue = "")
                            .ifEmpty { null },
                    ),
                )
            }

            try {
                openDocument(source)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (corrupt: ZipException) {
                AppResult.Failure(AppError.CorruptDocument(corrupt.message))
            } catch (truncated: EOFException) {
                AppResult.Failure(AppError.CorruptDocument(truncated.message))
            } catch (unreadable: IOException) {
                AppResult.Failure(AppError.FileAccess(unreadable.message))
            } catch (outOfMemory: OutOfMemoryError) {
                AppResult.Failure(AppError.OutOfMemory)
            } catch (unexpected: Throwable) {
                AppResult.Failure(AppError.Unexpected(unexpected))
            }
        }

    private fun openDocument(source: DocumentSource): AppResult<OpenDocument> {
        val bytes = source.openStream().use { it.readBytes() }
        val xmlBytes = if (isZipped(source.displayName, bytes)) {
            readFb2Entry(bytes) ?: return corrupt("the archive contains no FictionBook (.fb2) entry")
        } else {
            bytes
        }

        val document = try {
            Jsoup.parse(ByteArrayInputStream(xmlBytes), UTF_8, "", Parser.xmlParser())
        } catch (unparseable: RuntimeException) {
            return corrupt("the FictionBook XML is unreadable: ${unparseable.message}")
        }

        val chapters = readChapters(document)
        // A book whose sections carry titles but no text at all has nothing to read; reporting it
        // as empty beats opening the reader on a white page.
        if (chapters.isEmpty() || chapters.none { it.text.isNotBlank() }) {
            return AppResult.Failure(AppError.EmptyDocument)
        }

        return AppResult.Success(
            SimpleReflowableDocument(
                format = BookFormat.FB2,
                metadata = readMetadata(document),
                chapters = chapters,
                cover = readCover(document),
            ),
        )
    }

    /**
     * True when this source is an FB2.zip rather than a bare `.fb2`: either the name says so, or
     * the bytes start with the zip signature. Checking the signature matters because providers
     * routinely rename or mislabel the archive, while `PK` is not something XML text starts with.
     */
    private fun isZipped(displayName: String, bytes: ByteArray): Boolean =
        displayName.trim().lowercase().endsWith(".zip") ||
            (bytes.size >= 2 && bytes[0] == ZIP_SIGNATURE_FIRST && bytes[1] == ZIP_SIGNATURE_SECOND)

    /**
     * The bytes of the first `.fb2` entry worth reading: the first entry that is not under
     * `META-INF/` when one exists, else the first `.fb2` entry of any kind.
     */
    private fun readFb2Entry(bytes: ByteArray): ByteArray? {
        var firstAnywhere: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name.lowercase().endsWith(FB2_SUFFIX)) {
                    val content = zip.readBytes()
                    if (!entry.name.lowercase().startsWith(META_INF_PREFIX)) return content
                    if (firstAnywhere == null) firstAnywhere = content
                }
                entry = zip.nextEntry
            }
        }
        return firstAnywhere
    }

    /** Metadata from `description/title-info`, as documented on the class. */
    private fun readMetadata(document: Element): DocumentMetadata {
        val description = document.firstDescendant("description")
        val titleInfo = description?.directChild("title-info")
            ?: document.firstDescendant("title-info")
        val publishInfo = description?.directChild("publish-info")
            ?: document.firstDescendant("publish-info")

        val authors = titleInfo?.directChildren("author").orEmpty()
            .mapNotNull { author ->
                listOf("first-name", "middle-name", "last-name")
                    .mapNotNull { part -> author.directChild(part)?.text()?.trim()?.ifEmpty { null } }
                    .joinToString(" ")
                    .ifEmpty { null }
            }
            .joinToString(", ")
            .ifEmpty { null }

        val annotation = titleInfo?.directChild("annotation")?.let { element ->
            val paragraphs = element.directChildren("p")
                .map { it.text().trim() }
                .filter { it.isNotEmpty() }
            (if (paragraphs.isNotEmpty()) paragraphs.joinToString("\n\n") else element.text().trim())
                .ifEmpty { null }
        }
        val sequence = titleInfo?.directChildren("sequence")
            ?.mapNotNull { sequenceLabel(it) }
            ?.joinToString(", ")
            ?.ifEmpty { null }

        return DocumentMetadata(
            title = titleInfo?.directChild("book-title")?.text()?.trim()?.ifEmpty { null },
            author = authors,
            language = titleInfo?.directChild("lang")?.text()?.trim()?.ifEmpty { null },
            publisher = publishInfo?.directChild("publisher")?.text()?.trim()?.ifEmpty { null }
                ?: titleInfo?.directChild("publisher")?.text()?.trim()?.ifEmpty { null },
            // No series field exists, so the sequence rides in the description — behind the
            // annotation, which is the text a reader actually shows under the title.
            description = annotation ?: sequence?.let { "Series: $it" },
            identifier = publishInfo?.directChild("isbn")?.text()?.trim()?.ifEmpty { null },
        )
    }

    /** `name number` for a `<sequence>`, with any nested sequences appended after it. */
    private fun sequenceLabel(sequence: Element): String? {
        val name = sequence.attrValue("name")?.trim().orEmpty()
        val number = sequence.attrValue("number")?.trim().orEmpty()
        val own = listOf(name, number).filter { it.isNotEmpty() }.joinToString(" ")
        val nested = sequence.directChildren("sequence").mapNotNull { sequenceLabel(it) }
        return (listOf(own) + nested).filter { it.isNotEmpty() }
            .joinToString(" ")
            .ifEmpty { null }
    }

    /** The cover `<binary>`, base64-decoded; `null` when the book has none that decodes. */
    private fun readCover(document: Element): ByteArray? {
        val binaries = document.getAllElements().filter { it.isLocalTag("binary") }
        // A binary whose id starts with "cover" is the publisher's artwork; anything else is a
        // candidate only because producers do not always name it so.
        val candidates = binaries.sortedByDescending {
            it.attrValue("id")?.lowercase()?.startsWith("cover") == true
        }
        for (binary in candidates) {
            val base64 = binary.wholeText().filter { !it.isWhitespace() }
            if (base64.isEmpty()) continue
            val decoded = decodeBase64(base64)
            if (decoded != null) return decoded
        }
        return null
    }

    private fun decodeBase64(text: String): ByteArray? =
        try {
            Base64.getMimeDecoder().decode(text)
        } catch (notMime: IllegalArgumentException) {
            try {
                Base64.getDecoder().decode(text)
            } catch (notBase64: IllegalArgumentException) {
                null
            }
        }

    /**
     * The chapters of the readable body: the first `<body>` containing sections, else the first
     * body reduced to a single chapter of its own paragraphs (or, failing even those, its text).
     */
    private fun readChapters(document: Element): List<ParsedChapter> {
        val bodies = document.getAllElements().filter { it.isLocalTag("body") }
        val readable = bodies.firstOrNull { body ->
            body.getAllElements().any { it.isLocalTag("section") }
        } ?: bodies.firstOrNull()

        if (readable != null) {
            val chapters = mutableListOf<ParsedChapter>()
            readable.directChildren("section").forEach { walkSection(it, chapters) }
            if (chapters.isNotEmpty()) return chapters

            val blocks = readable.directChildren("p").mapNotNull { blockFor(it) }
            if (blocks.isNotEmpty()) {
                return listOf(
                    ParsedChapter(
                        title = null,
                        html = blocks.joinToString("\n") { it.html },
                        text = blocks.joinToString("\n\n") { it.text },
                    ),
                )
            }

            val text = readable.text().trim()
            if (text.isNotEmpty()) {
                return listOf(
                    ParsedChapter(title = null, html = plainTextToHtml(listOf(text)), text = text),
                )
            }
        }
        return emptyList()
    }

    /**
     * Appends [section]'s own chapter (when it has a title or content of its own) and then, in
     * order, the chapters of every nested section.
     */
    private fun walkSection(section: Element, out: MutableList<ParsedChapter>) {
        val title = section.directChild("title")
            ?.text()?.trim()?.replace(WHITESPACE_RUN, " ")?.ifEmpty { null }
        val blocks = section.children()
            .filter { it.localTag() in CONTENT_TAGS }
            .mapNotNull { blockFor(it) }

        if (title != null || blocks.any { it.text.isNotBlank() }) {
            out += ParsedChapter(
                title = title,
                html = blocks.joinToString("\n") { it.html },
                text = blocks.joinToString("\n\n") { it.text },
            )
        }
        section.directChildren("section").forEach { walkSection(it, out) }
    }

    /** One paragraph-shaped block in both renderings, or `null` for elements that carry neither. */
    private fun blockFor(element: Element): Block? = when (element.localTag()) {
        "p" -> Block(
            html = "<p>${inlineHtml(element)}</p>",
            text = inlineText(element),
        )
        "subtitle" -> Block(
            html = "<h2>${inlineHtml(element)}</h2>",
            text = inlineText(element),
        )
        // <image> points into <binary> elements this engine does not resolve as resources, and
        // <empty-line> is only a paragraph break: both are structure, not content.
        else -> null
    }

    /** The inline content of [element] as the reader's small HTML subset, text escaped. */
    private fun inlineHtml(element: Element): String = buildString {
        element.childNodes().forEach { appendInlineHtml(it, this) }
    }

    private fun appendInlineHtml(node: Node, out: StringBuilder) {
        when (node) {
            is TextNode -> out.append(escapeHtml(node.text()))
            is Element -> when (node.localTag()) {
                "emphasis" -> {
                    out.append("<em>")
                    node.childNodes().forEach { appendInlineHtml(it, out) }
                    out.append("</em>")
                }

                "strong" -> {
                    out.append("<strong>")
                    node.childNodes().forEach { appendInlineHtml(it, out) }
                    out.append("</strong>")
                }

                "strikethrough" -> {
                    out.append("<s>")
                    node.childNodes().forEach { appendInlineHtml(it, out) }
                    out.append("</s>")
                }

                "a" -> {
                    // A note link is a superscript reference, not a reading passage, so wrap its
                    // anchor in <sup> to render it small where the reference was written. The
                    // reader's sanitiser keeps the anchor; resolving it is left to it.
                    val isNote = node.attrValue("type")?.trim()
                        ?.equals("note", ignoreCase = true) == true
                    if (isNote) out.append("<sup>")
                    val href = escapeHtml(node.attrValue("href")?.trim().orEmpty().ifEmpty { "#" })
                    out.append("<a href=\"$href\">")
                    node.childNodes().forEach { appendInlineHtml(it, out) }
                    out.append("</a>")
                    if (isNote) out.append("</sup>")
                }

                "image" -> Unit
                else -> node.childNodes().forEach { appendInlineHtml(it, out) }
            }
        }
    }

    /** The inline content of [element] as plain text, whitespace collapsed to single spaces. */
    private fun inlineText(element: Element): String {
        val raw = buildString { element.childNodes().forEach { appendInlineText(it, this) } }
        return raw.replace(WHITESPACE_RUN, " ").trim()
    }

    private fun appendInlineText(node: Node, out: StringBuilder) {
        when (node) {
            is TextNode -> out.append(node.text())
            is Element -> when (node.localTag()) {
                "image" -> Unit
                "empty-line" -> out.append('\n')
                else -> node.childNodes().forEach { appendInlineText(it, out) }
            }
        }
    }

    private fun corrupt(reason: String): AppResult<OpenDocument> =
        AppResult.Failure(AppError.CorruptDocument(reason))

    /** One direct-child block of a section, in both of its renderings. */
    private data class Block(val html: String, val text: String)

    private companion object {
        const val UTF_8 = "UTF-8"
        const val FB2_SUFFIX = ".fb2"
        const val META_INF_PREFIX = "meta-inf/"
        const val ZIP_SIGNATURE_FIRST: Byte = 0x50 // 'P'
        const val ZIP_SIGNATURE_SECOND: Byte = 0x4B // 'K'

        /** Direct children of a `<section>` that carry readable content blocks. */
        val CONTENT_TAGS = setOf("p", "subtitle", "empty-line", "image")

        val WHITESPACE_RUN = Regex("\\s+")
    }
}
