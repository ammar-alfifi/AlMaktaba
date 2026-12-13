package com.mylibrary.feature.export

import com.google.common.truth.Truth.assertThat
import com.mylibrary.core.domain.model.Bookmark
import com.mylibrary.core.domain.model.LocatorKind
import com.mylibrary.core.domain.model.ReadingLocator
import com.mylibrary.core.domain.model.UniversalLocator
import org.junit.Test

class ObsidianExporterTest {

    @Test
    fun bookmarkNoteCarriesExactLocatorBackLink() {
        val bookmark = Bookmark(
            id = 1, bookId = 5,
            locator = ReadingLocator.Reflowable(chapterIndex = 2, charOffset = 450),
            label = "فصل ٣",
            excerpt = "إنّ الكتابَ صديقٌ لا يخون.",
            note = "أقتبسها في المقال.",
            createdAt = 1_700_000_000_000L,
        )
        val entry = ObsidianExporter.fromBookmark("رسالة الغفران", "أبو العلاء المعري", bookmark)
        val markdown = ObsidianExporter.noteMarkdown(entry)

        assertThat(markdown).contains("source: almaktaba")
        assertThat(markdown).contains("book: \"رسالة الغفران\"")
        assertThat(markdown).contains("[[رسالة الغفران#فصل 3]]")
        assertThat(markdown).contains("> إنّ الكتابَ صديقٌ لا يخون.")
        assertThat(markdown).contains("أقتبسها في المقال.")
        // The exact machine locator is in frontmatter so a future deep-link can reopen the spot.
        assertThat(markdown).contains("locator:")
        assertThat(
            UniversalLocator.parse(entry.locator.encoded()),
        ).isEqualTo(entry.locator)
    }

    @Test
    fun pdfLocatorLabelsUseOneBasedPages() {
        val locator = UniversalLocator(
            workId = 1, kind = LocatorKind.PDF_PAGE_RECT, anchor = "page=11", percent = 0.2f,
        )
        assertThat(ObsidianExporter.locatorLabel(locator)).isEqualTo("صفحة 12")
    }

    @Test
    fun percentLocatorLabelsUsePercent() {
        val locator = UniversalLocator.percentOnly(workId = 1, percent = 0.437f)
        assertThat(ObsidianExporter.locatorLabel(locator)).isEqualTo("عند 43٪")
    }

    @Test
    fun flashcardNoteHasFrontAndBack() {
        val locator = UniversalLocator.percentOnly(workId = 2, percent = 0.1f)
        val entry = ObsidianExporter.ExportEntry(
            bookTitle = "كتاب", locator = locator,
            front = "اشتريت ………… أمس.", back = "اشتريت الكتاب أمس.",
        )
        val markdown = ObsidianExporter.noteMarkdown(entry)
        assertThat(markdown).contains("**السؤال:** اشتريت ………… أمس.")
        assertThat(markdown).contains("**الجواب:** اشتريت الكتاب أمس.")
    }

    @Test
    fun bookIndexLinksEveryEntry() {
        val entries = listOf(
            ObsidianExporter.ExportEntry(
                bookTitle = "كتاب", locator = UniversalLocator.percentOnly(1, 0.1f),
                quote = "أول اقتباس طويل جدا في السطر الأول",
            ),
            ObsidianExporter.ExportEntry(
                bookTitle = "كتاب", locator = UniversalLocator.percentOnly(1, 0.9f),
                quote = "اقتباس أخير",
            ),
        )
        val markdown = ObsidianExporter.bookIndexMarkdown("كتاب", "مؤلف", entries)
        assertThat(markdown).contains("[[كتاب#عند 10٪]]")
        assertThat(markdown).contains("[[كتاب#عند 90٪]]")
        assertThat(markdown).contains("author:")
    }

    @Test
    fun fileNamesAreSafeAndKeepArabic() {
        assertThat(ObsidianExporter.fileNameFor("كتاب: الغفران/؟")).doesNotContain("/")
        assertThat(ObsidianExporter.fileNameFor("كتاب: الغفران/؟")).endsWith(".md")
        assertThat(ObsidianExporter.fileNameFor("   ")).isEqualTo("ملاحظة.md")
        val long = ObsidianExporter.fileNameFor("ك".repeat(300))
        assertThat(long.length).isAtMost(123)
    }
}
