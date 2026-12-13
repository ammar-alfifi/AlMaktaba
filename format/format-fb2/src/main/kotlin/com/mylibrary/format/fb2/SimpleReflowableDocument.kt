package com.mylibrary.format.fb2

import com.mylibrary.core.domain.engine.ReflowableDocument
import com.mylibrary.core.domain.model.BookFormat
import com.mylibrary.core.domain.model.Chapter
import com.mylibrary.core.domain.model.DocumentMetadata
import com.mylibrary.core.domain.model.EngineCapabilities
import com.mylibrary.core.domain.model.ReadingLocator
import com.mylibrary.core.domain.model.SearchHit
import com.mylibrary.core.domain.model.TocEntry
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.nodes.Element

/**
 * One chapter already parsed by an engine, in the two shapes the reader needs.
 *
 * Engines (`:format:format-fb2`) do all of their format-specific work up front — there is no file
 * handle left to seek in afterwards — so a chapter arrives here as finished [html] together with
 * the [text] that [SimpleReflowableDocument.chapterText] and search are defined over. Keeping the
 * two side by side is what guarantees that a search offset indexes the same string the reader
 * displays: it is a substring of [text], never of the markup.
 */
internal data class ParsedChapter(
    val title: String?,
    val html: String,
    val text: String,
)

/**
 * A [ReflowableDocument] over chapters an engine has already parsed.
 *
 * Shared by the FictionBook and DOCX engines because, once either format is decoded, there is
 * nothing format-specific left: a list of chapters, an optional cover, and metadata. What the
 * reader asks of a reflowable document is chapter by index, HTML or plain text, search, an
 * outline, and a cover — every one of which is answered from memory here, with no I/O and nothing
 * that can fail asynchronously. That is the same shape as the plain-text engine's document and it
 * is deliberate: neither FB2 nor DOCX carries fonts or resolvable resources this engine honours,
 * and [ReflowableDocument.resource] / `embeddedFonts()` / `resolveLink` therefore keep their
 * interface defaults (`null`, empty, `null`).
 *
 * Links inside a chapter are the one place this shows. An FB2 footnote link is emitted as a plain
 * same-chapter anchor (`<a href="#id">`), which the reader's HTML sanitiser keeps; resolving it to
 * a character offset would need an anchor index this in-memory shape does not build, so
 * `resolveLink` stays at its default and the anchor is inert rather than wrong.
 *
 * @param cover the decoded cover-image bytes, typically from an FB2 `<binary>` element, or `null`
 *   when the book declares none. Stored defensively copied and handed out copied, so a caller
 *   mutating the array it received cannot corrupt the document for the next reader.
 */
internal class SimpleReflowableDocument(
    override val format: BookFormat,
    override val metadata: DocumentMetadata,
    chapters: List<ParsedChapter>,
    cover: ByteArray? = null,
) : ReflowableDocument {

    private val chapters: List<ParsedChapter> = chapters.toList()

    private val coverBytes: ByteArray? = cover?.copyOf()

    init {
        require(this.chapters.isNotEmpty()) { "A document with no chapters cannot be opened" }
    }

    /**
     * Searchable and text-extractable by construction — both are served from the decoded chapters.
     * [EngineCapabilities.hasOutline] is only true when some chapter actually carries a title: an
     * untitled DOCX still has chapters, but an outline of invented names would be decoration, so
     * the reader hides the control instead.
     */
    override val capabilities: EngineCapabilities = EngineCapabilities(
        canSearch = true,
        canExtractText = true,
        canRenderPages = false,
        hasOutline = chapters.any { it.title != null },
    )

    /** One flat entry per chapter, in reading order. */
    override val outline: List<TocEntry> = this.chapters.mapIndexed { index, chapter ->
        TocEntry(
            title = chapter.title ?: "Chapter ${index + 1}",
            locator = ReadingLocator.Reflowable(chapterIndex = index, charOffset = 0),
            level = 0,
        )
    }

    override val chapterCount: Int get() = chapters.size

    override fun chapter(index: Int): Chapter {
        checkIndex(index)
        return Chapter(
            index = index,
            title = chapters[index].title,
            locator = ReadingLocator.Reflowable(chapterIndex = index, charOffset = 0),
        )
    }

    override suspend fun chapterHtml(index: Int): String {
        checkIndex(index)
        return chapters[index].html
    }

    override suspend fun chapterText(index: Int): String {
        checkIndex(index)
        return chapters[index].text
    }

    /**
     * Finds [query] case-insensitively, in reading order.
     *
     * A deliberately naive scan: these formats are decoded whole, so the text is already in the
     * heap and a plain `indexOf` per chapter is the simplest correct answer — the same trade the
     * plain-text engine makes. A match is never reported across a chapter break, because the
     * break is not part of either chapter's text and there would be no offset to highlight. Each
     * hit carries a ±40-character snippet window with [SearchHit.matchStart]/[SearchHit.matchEnd]
     * pointing at the match inside it, and its label is the chapter title, which is what the
     * results list shows beside the snippet.
     */
    override suspend fun search(query: String, limit: Int): List<SearchHit> {
        if (query.isBlank() || limit <= 0) return emptyList()

        return withContext(Dispatchers.Default) {
            val hits = ArrayList<SearchHit>(minOf(limit, INITIAL_HIT_CAPACITY))
            for (index in chapters.indices) {
                coroutineContext.ensureActive()
                val chapter = chapters[index]
                val text = chapter.text
                var from = 0

                while (hits.size < limit) {
                    val matchStart = text.indexOf(query, from, ignoreCase = true)
                    if (matchStart < 0) break
                    val matchEnd = matchStart + query.length
                    val snippetStart = (matchStart - SNIPPET_PADDING).coerceAtLeast(0)
                    val snippetEnd = (matchEnd + SNIPPET_PADDING).coerceAtMost(text.length)
                    hits += SearchHit(
                        locator = ReadingLocator.Reflowable(index, matchStart),
                        label = chapter.title,
                        snippet = text.substring(snippetStart, snippetEnd),
                        matchStart = matchStart - snippetStart,
                        matchEnd = matchEnd - snippetStart,
                    )
                    from = matchEnd
                }

                if (hits.size >= limit) break
            }
            hits
        }
    }

    override suspend fun coverImage(): ByteArray? = coverBytes?.copyOf()

    /**
     * Neither FB2 nor DOCX resources are resolvable after decoding (FB2 binaries were either
     * decoded as the cover or are inline images this engine skips; DOCX media is not extracted),
     * so every resource request is a miss. Declared explicitly because [ReflowableDocument]
     * leaves `resource` abstract — there is no default to inherit.
     */
    override suspend fun resource(path: String): ByteArray? = null

    /**
     * Idempotent, and deliberately a no-op: everything this document serves is already decoded in
     * memory, so there is no handle to release and nothing for a second [close] to get wrong. The
     * chapters stay answerable after closing — a UI still animating the book off screen may ask
     * for its count — which costs a few kilobytes of parsed text the garbage collector will
     * reclaim with the document itself.
     */
    override fun close() = Unit

    private fun checkIndex(index: Int) {
        require(index in chapters.indices) {
            "Chapter $index is out of bounds: this document has ${chapters.size} chapters"
        }
    }

    private companion object {
        /** Half of the eighty-character window a hit is reported in. */
        const val SNIPPET_PADDING = 40

        const val INITIAL_HIT_CAPACITY = 32
    }
}

/**
 * Escapes the four characters that are unsafe in HTML text and attribute values: `&`, `<`, `>` and
 * `"`. Single quotes are left alone — every attribute this module emits is double-quoted.
 */
internal fun escapeHtml(text: String): String = buildString(text.length) {
    for (ch in text) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            else -> append(ch)
        }
    }
}

/** Wraps plain paragraphs in the `<p>` shape the reader renders every reflowable format in. */
internal fun plainTextToHtml(paragraphs: List<String>): String =
    paragraphs.joinToString("\n") { paragraph -> "<p>${escapeHtml(paragraph)}</p>" }

/**
 * The element's tag with any namespace prefix removed and case folded, e.g. `w:pPr` → `ppr`,
 * `FictionBook` → `fictionbook`.
 *
 * Both formats are namespace-heavy (`l:href`, `w:val`, `dc:title`) and jsoup's XML parser keeps
 * prefixes in the tag and attribute names, so matching on the local name is what lets one engine
 * read a book whether its producer used a default namespace, a prefixed one, or none at all.
 */
internal fun Element.localTag(): String = tagName().substringAfter(':').lowercase()

/** True when this element's local tag name is [name], ignoring namespace prefix and case. */
internal fun Element.isLocalTag(name: String): Boolean = localTag() == name.lowercase()

/**
 * The value of the first attribute whose local name is one of [names], or `null`.
 *
 * Namespace-agnostic for the same reason as [localTag]: an FB2 image link is `l:href`, a DOCX
 * style value is `w:val`, and a producer that writes plain `href`/`val` must read identically.
 */
internal fun Element.attrValue(vararg names: String): String? {
    val wanted = names.map { it.lowercase() }.toSet()
    for (attribute in attributes()) {
        val local = attribute.key.substringAfter(':').lowercase()
        if (local in wanted) return attribute.value
    }
    return null
}

/** Direct child elements with local tag [name], in document order. */
internal fun Element.directChildren(name: String): List<Element> =
    children().filter { it.isLocalTag(name) }

/** The first direct child element with local tag [name], or `null`. */
internal fun Element.directChild(name: String): Element? = directChildren(name).firstOrNull()

/** The first descendant (in document order) with local tag [name], or `null`. */
internal fun Element.firstDescendant(name: String): Element? =
    getAllElements().firstOrNull { it !== this && it.isLocalTag(name) }
