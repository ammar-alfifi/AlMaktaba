package com.mylibrary.format.fb2

import com.google.common.truth.Truth.assertThat
import com.mylibrary.core.common.AppError
import com.mylibrary.core.common.errorOrNull
import com.mylibrary.core.domain.model.BookFormat
import com.mylibrary.core.domain.model.ReadingLocator
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * The DOCX engine, exercised through its public contract.
 *
 * The fixture is a real package built in memory: a `word/document.xml` with two heading levels,
 * a table paragraph, a hyperlink run and spacer paragraphs, beside a `docProps/core.xml` carrying
 * the title the metadata assertions read.
 */
class DocxEngineTest {

    private val engine = DocxEngine()

    @Test
    fun `supports only docx`() {
        assertThat(engine.supports(BookFormat.DOCX)).isTrue()
        assertThat(engine.supports(BookFormat.PDF)).isFalse()
        assertThat(engine.supports(BookFormat.EPUB)).isFalse()
        assertThat(engine.supports(BookFormat.FB2)).isFalse()
    }

    @Test
    fun `reads title and author from the core properties`() {
        val document = openReflowable(engine, DOCX_BYTES)

        assertThat(document.format).isEqualTo(BookFormat.DOCX)
        assertThat(document.metadata.title).isEqualTo("عنوان المستند")
        assertThat(document.metadata.author).isEqualTo("ليلى حسين")
    }

    @Test
    fun `headings split the document into chapters`() {
        val document = openReflowable(engine, DOCX_BYTES)

        assertThat(document.chapterCount).isEqualTo(2)
        assertThat(document.chapter(0).title).isEqualTo("الفصل الأول")
        assertThat(document.chapter(1).title).isEqualTo("قسم فرعي")
        assertThat(document.capabilities.hasOutline).isTrue()
        assertThat(document.outline.map { it.title })
            .containsExactly("الفصل الأول", "قسم فرعي")
            .inOrder()
    }

    @Test
    fun `chapter text carries the paragraph runs in order`() {
        val document = openReflowable(engine, DOCX_BYTES)

        assertThat(document.textOf(0)).contains("مرحبا بالعالم")
        // The table cell's paragraph is text like any other, in reading order.
        assertThat(document.textOf(0)).contains("نص الخلية")
        // And so is a hyperlink's run, which is w:t like every other run.
        assertThat(document.textOf(1)).contains("الموقع")
        assertThat(document.textOf(1)).contains("نص القسم الفرعي")
    }

    @Test
    fun `headings render as heading html and body as paragraphs`() {
        val document = openReflowable(engine, DOCX_BYTES)

        assertThat(document.htmlOf(0)).contains("<h1>الفصل الأول</h1>")
        assertThat(document.htmlOf(0)).contains("<p>مرحبا بالعالم</p>")
        assertThat(document.htmlOf(1)).contains("<h2>قسم فرعي</h2>")
        assertThat(document.htmlOf(1)).contains("<p>نص القسم الفرعي</p>")
    }

    @Test
    fun `search finds text in the chapter that carries it`() {
        val document = openReflowable(engine, DOCX_BYTES)

        val hit = runBlocking { document.search("بالعالم") }.first()

        assertThat(hit.locator).isEqualTo(
            ReadingLocator.Reflowable(
                chapterIndex = 0,
                charOffset = document.textOf(0).indexOf("بالعالم"),
            ),
        )
        assertThat(hit.label).isEqualTo("الفصل الأول")
        assertThat(hit.snippet.substring(hit.matchStart, hit.matchEnd)).isEqualTo("بالعالم")
    }

    @Test
    fun `a document without headings is a single untitled chapter`() {
        val bytes = docxBytes(
            documentXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>الفقرة الأولى</w:t></w:r></w:p>
                    <w:p><w:r><w:t>الفقرة الثانية</w:t></w:r></w:p>
                  </w:body>
                </w:document>
            """.trimIndent(),
        )

        val document = openReflowable(engine, bytes)

        assertThat(document.chapterCount).isEqualTo(1)
        assertThat(document.chapter(0).title).isNull()
        assertThat(document.capabilities.hasOutline).isFalse()
        assertThat(document.textOf(0)).contains("الفقرة الثانية")
        // No core properties part: absence of metadata, not a failure.
        assertThat(document.metadata.title).isNull()
        assertThat(document.metadata.author).isNull()
    }

    @Test
    fun `content before the first heading is an untitled opening chapter`() {
        val bytes = docxBytes(
            documentXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>صفحة العنوان</w:t></w:r></w:p>
                    <w:p>
                      <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                      <w:r><w:t>الفصل الأول</w:t></w:r>
                    </w:p>
                    <w:p><w:r><w:t>نص الفصل</w:t></w:r></w:p>
                  </w:body>
                </w:document>
            """.trimIndent(),
        )

        val document = openReflowable(engine, bytes)

        assertThat(document.chapterCount).isEqualTo(2)
        assertThat(document.chapter(0).title).isNull()
        assertThat(document.textOf(0)).contains("صفحة العنوان")
        assertThat(document.chapter(1).title).isEqualTo("الفصل الأول")
    }

    @Test
    fun `a zip with no document part is corrupt`() {
        val bytes = zipOf(listOf("docProps/core.xml" to CORE_XML.asBytes()))

        val result = openResult(engine, bytes)

        assertThat(result.errorOrNull()).isInstanceOf(AppError.CorruptDocument::class.java)
    }

    @Test
    fun `a document of empty paragraphs is empty`() {
        val bytes = docxBytes(
            documentXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body><w:p/><w:p><w:r><w:t>   </w:t></w:r></w:p></w:body>
                </w:document>
            """.trimIndent(),
        )

        val result = openResult(engine, bytes)

        assertThat(result.errorOrNull()).isEqualTo(AppError.EmptyDocument)
    }

    @Test
    fun `docx declares no cover image`() {
        val document = openReflowable(engine, DOCX_BYTES)

        val cover = runBlocking { document.coverImage() }

        assertThat(cover).isNull()
    }

    private companion object {
        val DOCX_BYTES: ByteArray = docxBytes(DOCUMENT_XML, CORE_XML)

        fun docxBytes(documentXml: String, coreXml: String? = null): ByteArray {
            val entries = mutableListOf("word/document.xml" to documentXml.asBytes())
            if (coreXml != null) entries += "docProps/core.xml" to coreXml.asBytes()
            return zipOf(entries)
        }

        const val DOCUMENT_XML = """<?xml version="1.0" encoding="UTF-8"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <w:body>
    <w:p>
      <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
      <w:r><w:t>الفصل الأول</w:t></w:r>
    </w:p>
    <w:p>
      <w:r><w:t>مرحبا بالعالم</w:t></w:r>
    </w:p>
    <w:tbl>
      <w:tr><w:tc>
        <w:p><w:r><w:t>نص الخلية</w:t></w:r></w:p>
      </w:tc></w:tr>
    </w:tbl>
    <w:p>
      <w:pPr><w:pStyle w:val="Heading2"/></w:pPr>
      <w:r><w:t>قسم فرعي</w:t></w:r>
    </w:p>
    <w:p>
      <w:r><w:t>زوروا </w:t></w:r>
      <w:hyperlink r:id="rId5"><w:r><w:t>الموقع</w:t></w:r></w:hyperlink>
      <w:r><w:t> اليوم</w:t></w:r>
    </w:p>
    <w:p>
      <w:r><w:t>نص القسم الفرعي</w:t></w:r>
    </w:p>
    <w:p/>
  </w:body>
</w:document>
"""

        const val CORE_XML = """<?xml version="1.0" encoding="UTF-8"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
                   xmlns:dc="http://purl.org/dc/elements/1.1/">
  <dc:title>عنوان المستند</dc:title>
  <dc:creator>ليلى حسين</dc:creator>
</cp:coreProperties>
"""
    }
}
