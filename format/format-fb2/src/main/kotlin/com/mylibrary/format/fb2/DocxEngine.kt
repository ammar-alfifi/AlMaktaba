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
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

/**
 * Decodes Word `.docx` files — an Open XML zip whose readable text is `word/document.xml`.
 *
 * A DOCX has no chapters of its own: it is one flow of paragraphs, tables included, with heading
 * *styles* marking where chapters begin. This engine walks every `w:p` in document order — body
 * paragraphs and paragraphs nested in table cells alike — and starts a new chapter at each
 * paragraph whose paragraph style is a `Heading` style, titled with the heading's own text. A
 * document with no headings is a single chapter; content before the first heading is an untitled
 * opening chapter. The heading text also stays at the head of its chapter's text and HTML —
 * `<h1>`…`<h6>` by level, `<p>` for everything else — so search finds it where the reader shows
 * it rather than only in the outline.
 *
 * Paragraph text is the concatenation of its `w:t` runs in document order, with `w:tab` a space
 * and `w:br`/`w:cr` a line break. Hyperlink runs need no special case: their text is `w:t` too.
 * Empty paragraphs are skipped, so a Word document's spacer paragraphs do not become blank lines
 * between the paragraphs that carry text.
 *
 * Metadata comes from `docProps/core.xml` (`dc:title` / `dc:creator`) when the package carries
 * one — many producers omit it, and a missing core-properties part is an absence, not an error.
 *
 * Stateless and thread-safe: one instance can be shared, and every call to [open] returns an
 * independent [SimpleReflowableDocument]. Nothing thrown here escapes: an unreadable stream is
 * [AppError.FileAccess], a zip with no `word/document.xml` is [AppError.CorruptDocument], and a
 * document with no recoverable text is [AppError.EmptyDocument].
 */
class DocxEngine : DocumentEngine {

    override fun supports(format: BookFormat): Boolean = format == BookFormat.DOCX

    /**
     * Opens a DOCX [source].
     *
     * [password] is ignored: a password-protected DOCX is an encrypted OLE package, not a zip,
     * and fails here as corrupt rather than prompting — encrypting Office files that way is rare
     * enough that no password flow exists for it.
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
        val entries = readEntries(bytes)
        val documentBytes = entries[DOCUMENT_PART]
            ?: return corrupt("$DOCUMENT_PART is missing: this is not a Word document")

        val document = try {
            Jsoup.parse(ByteArrayInputStream(documentBytes), UTF_8, "", Parser.xmlParser())
        } catch (unparseable: RuntimeException) {
            return corrupt("word/document.xml is unreadable: ${unparseable.message}")
        }

        val chapters = readChapters(document)
        if (chapters.isEmpty() || chapters.none { it.text.isNotBlank() }) {
            return AppResult.Failure(AppError.EmptyDocument)
        }

        return AppResult.Success(
            SimpleReflowableDocument(
                format = BookFormat.DOCX,
                metadata = readMetadata(entries[CORE_PROPERTIES_PART]),
                chapters = chapters,
            ),
        )
    }

    /** The parts this engine reads, by package name; anything else in the zip is not text. */
    private fun readEntries(bytes: ByteArray): Map<String, ByteArray> {
        val wanted = setOf(DOCUMENT_PART, CORE_PROPERTIES_PART)
        val found = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                // Package part names are case-sensitive in the spec but sloppy in the wild.
                val part = wanted.firstOrNull { it.equals(entry.name, ignoreCase = true) }
                if (part != null && part !in found) found[part] = zip.readBytes()
                entry = zip.nextEntry
            }
        }
        return found
    }

    /** Title and author from `docProps/core.xml`, both `null` when the part is absent. */
    private fun readMetadata(corePropertiesBytes: ByteArray?): DocumentMetadata {
        if (corePropertiesBytes == null) return DocumentMetadata()
        val core = try {
            Jsoup.parse(ByteArrayInputStream(corePropertiesBytes), UTF_8, "", Parser.xmlParser())
        } catch (unparseable: RuntimeException) {
            // Metadata is garnish: a broken core-properties part must not cost the reader the book.
            return DocumentMetadata()
        }
        // Local-name matching reads dc:title / dc:creator under any prefix a producer chose.
        fun localText(name: String): String? =
            core.firstDescendant(name)?.text()?.trim()?.ifEmpty { null }

        return DocumentMetadata(
            title = localText("title"),
            author = localText("creator"),
        )
    }

    /**
     * Splits the document's paragraphs into chapters at heading-styled paragraphs, as documented
     * on the class. Paragraphs are collected from the whole document in order — `w:tbl` cells
     * included — because reading order in the XML part *is* reading order in the document.
     */
    private fun readChapters(document: Element): List<ParsedChapter> {
        val chapters = mutableListOf<ParsedChapter>()
        var title: String? = null
        var htmlBlocks = mutableListOf<String>()
        var textBlocks = mutableListOf<String>()

        fun finishChapter() {
            if (title != null || textBlocks.any { it.isNotBlank() }) {
                chapters += ParsedChapter(
                    title = title,
                    html = htmlBlocks.joinToString("\n"),
                    text = textBlocks.joinToString("\n\n"),
                )
            }
            title = null
            htmlBlocks = mutableListOf()
            textBlocks = mutableListOf()
        }

        for (paragraph in document.getAllElements().filter { it.isLocalTag("p") }) {
            val text = paragraphText(paragraph)
            if (text.isBlank()) continue

            val headingLevel = headingLevel(paragraph)
            if (headingLevel != null) {
                finishChapter()
                title = text
                htmlBlocks += "<h$headingLevel>${escapeHtml(text)}</h$headingLevel>"
            } else {
                htmlBlocks += "<p>${escapeHtml(text)}</p>"
            }
            textBlocks += text
        }
        finishChapter()
        return chapters
    }

    /**
     * The heading level (1..6) this paragraph's style asks for, or `null` for body text.
     *
     * The style is the `w:val` of the `w:pStyle` inside the paragraph's `w:pPr`. Producers write
     * it as `Heading1`, `Heading 1` or with different casing, so spaces are removed and the check
     * is case-insensitive; a heading style whose number does not parse degrades to level 1 rather
     * than to body text, because its author still meant a heading.
     */
    private fun headingLevel(paragraph: Element): Int? {
        val properties = paragraph.directChild("ppr") ?: paragraph.firstDescendant("ppr")
        val style = properties?.firstDescendant("pstyle")
            ?.attrValue("val")
            ?.trim()
            ?: return null
        val compact = style.replace(" ", "")
        if (!compact.startsWith(HEADING_PREFIX, ignoreCase = true)) return null
        val level = compact.substring(HEADING_PREFIX.length).firstOrNull { it.isDigit() }
            ?.digitToInt()
            ?: 1
        return level.coerceIn(MIN_HEADING_LEVEL, MAX_HEADING_LEVEL)
    }

    /**
     * A paragraph's text: its `w:t` runs concatenated in document order, `w:tab` as a space and
     * `w:br`/`w:cr` as a line break. Runs are read from their own text nodes rather than
     * [Element.text] so that significant spaces at a run boundary survive.
     */
    private fun paragraphText(paragraph: Element): String {
        val out = StringBuilder()
        for (element in paragraph.getAllElements()) {
            when {
                element === paragraph -> Unit
                element.isLocalTag("t") -> element.childNodes()
                    .filterIsInstance<TextNode>()
                    .forEach { out.append(it.text()) }

                element.isLocalTag("tab") -> out.append(' ')
                element.isLocalTag("br") || element.isLocalTag("cr") -> out.append('\n')
            }
        }
        return out.toString().trim()
    }

    private fun corrupt(reason: String): AppResult<OpenDocument> =
        AppResult.Failure(AppError.CorruptDocument(reason))

    private companion object {
        const val UTF_8 = "UTF-8"
        const val DOCUMENT_PART = "word/document.xml"
        const val CORE_PROPERTIES_PART = "docProps/core.xml"
        const val HEADING_PREFIX = "Heading"
        const val MIN_HEADING_LEVEL = 1
        const val MAX_HEADING_LEVEL = 6
    }
}
