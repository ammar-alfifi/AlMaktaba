package com.mylibrary.feature.export

import com.mylibrary.core.domain.knowledge.Flashcard
import com.mylibrary.core.domain.model.Bookmark
import com.mylibrary.core.domain.model.LocatorKind
import com.mylibrary.core.domain.model.ReadingLocator
import com.mylibrary.core.domain.model.UniversalLocator

/**
 * Markdown generation for the Obsidian vault (PLAN Phase 5, completing the "ذاكرة القراءة" loop).
 *
 * Each annotation becomes one note whose heading link is `[[Book title#place]]` — Obsidian's
 * heading-link syntax — and whose body quotes the passage and links back to the exact
 * [UniversalLocator] inside AlMaktaba, so a note is never a dead end: open the vault note, follow
 * the reference, land on the same paragraph.
 *
 * Generation is pure string work. Writing the files through SAF belongs to the host app
 * (`:app-personal`), keeping this module free of Android and trivially testable.
 */
object ObsidianExporter {

    /** One annotation to export: a bookmark/highlight or a flashcard, with its source book. */
    data class ExportEntry(
        val bookTitle: String,
        val author: String? = null,
        val locator: UniversalLocator,
        val quote: String? = null,
        val note: String? = null,
        /** Flashcard sides, when this entry is a card rather than a bookmark. */
        val front: String? = null,
        val back: String? = null,
        val createdAtEpochMs: Long = 0L,
    )

    fun fromBookmark(bookTitle: String, author: String?, bookmark: Bookmark): ExportEntry =
        ExportEntry(
            bookTitle = bookTitle,
            author = author,
            locator = UniversalLocator.fromReadingLocator(
                bookId = bookmark.bookId,
                locator = bookmark.locator,
                paragraphText = bookmark.excerpt,
            ),
            quote = bookmark.excerpt,
            note = bookmark.note,
            createdAtEpochMs = bookmark.createdAt,
        )

    fun fromFlashcard(bookTitle: String, author: String?, card: Flashcard): ExportEntry =
        ExportEntry(
            bookTitle = bookTitle,
            author = author,
            locator = card.locator,
            quote = card.back,
            front = card.front,
            back = card.back,
            createdAtEpochMs = card.createdAtEpochMs,
        )

    /** The vault note for one entry: YAML frontmatter, the back-link, then quote/note/card. */
    fun noteMarkdown(entry: ExportEntry): String = buildString {
        append("---\n")
        append("source: almaktaba\n")
        append("book: ${yamlScalar(entry.bookTitle)}\n")
        entry.author?.let { append("author: ${yamlScalar(it)}\n") }
        append("locator: ${yamlScalar(entry.locator.encoded())}\n")
        append("place: ${yamlScalar(locatorLabel(entry.locator))}\n")
        append("---\n\n")
        append("# ${entry.bookTitle}\n\n")
        append("[[${entry.bookTitle}#${locatorLabel(entry.locator)}]]\n\n")
        if (entry.front != null && entry.back != null) {
            append("## بطاقة\n\n")
            append("**السؤال:** ${entry.front}\n\n")
            append("**الجواب:** ${entry.back}\n")
        } else {
            entry.quote?.takeIf { it.isNotBlank() }?.let { quote ->
                append("> ")
                append(quote.replace("\n", "\n> "))
                append("\n\n")
            }
            entry.note?.takeIf { it.isNotBlank() }?.let { note ->
                append(note)
                if (!note.endsWith("\n")) append("\n")
            }
        }
    }

    /** A per-book index note linking every exported entry from that book, in reading order. */
    fun bookIndexMarkdown(bookTitle: String, author: String?, entries: List<ExportEntry>): String =
        buildString {
            append("---\n")
            append("source: almaktaba-index\n")
            append("book: ${yamlScalar(bookTitle)}\n")
            author?.let { append("author: ${yamlScalar(it)}\n") }
            append("---\n\n")
            append("# ${escapeMarkdown(bookTitle)}\n\n")
            for (entry in entries) {
                append("- [[${bookTitle}#${locatorLabel(entry.locator)}]] — ${locatorLabel(entry.locator)}")
                entry.quote?.takeIf { it.isNotBlank() }?.let { quote ->
                    append(": ${quote.lineSequence().first().take(80)}")
                }
                append("\n")
            }
        }

    /** Human-readable place label used in `[[Book#place]]` links (Arabic-first, like the app). */
    fun locatorLabel(locator: UniversalLocator): String = when (locator.kind) {
        LocatorKind.PDF_PAGE_RECT, LocatorKind.CBZ_PAGE_BUBBLE -> {
            val page = locator.anchor.substringAfter("page=").substringBefore('&').toIntOrNull()
            if (page != null) "صفحة ${page + 1}" else percentLabel(locator)
        }
        LocatorKind.CHAPTER_CHAR -> {
            val chapter = locator.anchor.substringAfter("chapter=").substringBefore('&').toIntOrNull()
            if (chapter != null) "فصل ${chapter + 1}" else percentLabel(locator)
        }
        LocatorKind.CFI -> "موضع ${locator.anchor.take(40)}"
        LocatorKind.PERCENT -> percentLabel(locator)
    }

    private fun percentLabel(locator: UniversalLocator): String {
        val percent = locator.percent ?: return "بداية الكتاب"
        return "عند ${(percent * 100).toInt()}٪"
    }

    /**
     * A filesystem-safe note file name for [title]: path separators and control characters are
     * replaced, the result is trimmed and length-capped. Arabic letters pass through untouched —
     * they are legal in file names on every target filesystem.
     */
    fun fileNameFor(title: String): String {
        val cleaned = title.map { ch ->
            if (ch in "\\/:*?\"<>|" || ch.code < 32) '-' else ch
        }.joinToString("").trim().trim('.')
        val base = cleaned.ifBlank { "ملاحظة" }
        return base.take(MAX_FILE_NAME_LENGTH).trim() + ".md"
    }

    private fun yamlScalar(value: String): String {
        val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
        return "\"$escaped\""
    }

    private fun escapeMarkdown(text: String): String =
        text.replace(Regex("([\\\\`*_{}\\[\\]()#+\\-.!|>])"), "\\\\$1")

    private const val MAX_FILE_NAME_LENGTH = 120
}

/** Convenience conversion from the reader's native locator (bookmarks carry no universal one). */
fun ReadingLocator.toUniversalForExport(bookId: Long, paragraphText: String? = null): UniversalLocator =
    UniversalLocator.fromReadingLocator(bookId = bookId, locator = this, paragraphText = paragraphText)
