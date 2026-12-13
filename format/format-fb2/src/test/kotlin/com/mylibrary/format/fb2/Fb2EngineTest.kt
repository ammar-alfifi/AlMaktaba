package com.mylibrary.format.fb2

import com.google.common.truth.Truth.assertThat
import com.mylibrary.core.common.AppError
import com.mylibrary.core.common.errorOrNull
import com.mylibrary.core.domain.model.BookFormat
import com.mylibrary.core.domain.model.ReadingLocator
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Test

/**
 * The FictionBook engine, exercised through its public contract.
 *
 * The fixture is deliberately ordinary in shape and awkward in detail: a namespaced document, an
 * author in three parts, a sequence with no annotation beside it, a section nested inside the
 * first, inline emphasis and a note link, and the cover as base64 — the combination real FB2 files
 * actually arrive in.
 */
class Fb2EngineTest {

    private val engine = Fb2Engine()

    @Test
    fun `supports only fb2`() {
        assertThat(engine.supports(BookFormat.FB2)).isTrue()
        assertThat(engine.supports(BookFormat.PDF)).isFalse()
        assertThat(engine.supports(BookFormat.EPUB)).isFalse()
        assertThat(engine.supports(BookFormat.DOCX)).isFalse()
    }

    @Test
    fun `reads the title-info metadata`() {
        val document = openReflowable(engine, FB2_XML.asBytes())

        assertThat(document.format).isEqualTo(BookFormat.FB2)
        assertThat(document.metadata.title).isEqualTo("كتاب الاختبار")
        assertThat(document.metadata.author).isEqualTo("ليلى الوسطى حسين")
        assertThat(document.metadata.language).isEqualTo("ar")
        assertThat(document.metadata.publisher).isEqualTo("دار النشر")
        assertThat(document.metadata.identifier).isEqualTo("978-9933-00-000-0")
        // No annotation in the fixture, so the sequence carries the description.
        assertThat(document.metadata.description).isEqualTo("Series: سلسلة 2")
    }

    @Test
    fun `the annotation takes the description when the book has one`() {
        val xml = FB2_XML.replace(
            "<lang>ar</lang>",
            "<annotation><p>وصف الكتاب ومجاله</p></annotation>\n<lang>ar</lang>",
        )

        val document = openReflowable(engine, xml.asBytes())

        assertThat(document.metadata.description).isEqualTo("وصف الكتاب ومجاله")
    }

    @Test
    fun `nested sections become their own chapters in reading order`() {
        val document = openReflowable(engine, FB2_XML.asBytes())

        assertThat(document.chapterCount).isEqualTo(3)
        assertThat(document.chapter(0).title).isEqualTo("الفصل الأول")
        assertThat(document.chapter(1).title).isEqualTo("قسم متداخل")
        assertThat(document.chapter(2).title).isEqualTo("الفصل الثاني")
        assertThat(document.chapter(0).locator)
            .isEqualTo(ReadingLocator.Reflowable(chapterIndex = 0, charOffset = 0))
        assertThat(document.capabilities.hasOutline).isTrue()
        assertThat(document.capabilities.canSearch).isTrue()
        assertThat(document.outline.map { it.title })
            .containsExactly("الفصل الأول", "قسم متداخل", "الفصل الثاني")
            .inOrder()
    }

    @Test
    fun `inline markup maps onto the reader html subset`() {
        val document = openReflowable(engine, FB2_XML.asBytes())

        val html = document.htmlOf(0)
        assertThat(html).contains("<h2>مقدمة الفصل</h2>")
        assertThat(html).contains("<em>بك</em>")
        assertThat(html).contains("<strong>الكتاب</strong>")
        assertThat(html).contains("<s>محذوفة</s>")
        assertThat(html).contains("<sup><a href=\"#note1\">١</a></sup>")
    }

    @Test
    fun `chapter text is the plain paragraphs joined`() {
        val document = openReflowable(engine, FB2_XML.asBytes())

        assertThat(document.textOf(0)).contains("مرحبا بك في الكتاب")
        assertThat(document.textOf(0)).contains("فقرة ثانية")
        assertThat(document.textOf(1)).contains("نص القسم المتداخل")
        assertThat(document.textOf(2)).contains("نص الفصل الثاني")
    }

    @Test
    fun `the cover binary is returned as its decoded bytes`() {
        val document = openReflowable(engine, FB2_XML.asBytes())

        val cover = runBlocking { document.coverImage() }

        assertArrayEquals(byteArrayOf(1, 2, 3), cover)
    }

    @Test
    fun `search finds an arabic word in its chapter`() {
        val document = openReflowable(engine, FB2_XML.asBytes())

        val hit = runBlocking { document.search("الكتاب") }.first()

        assertThat(hit.locator).isEqualTo(
            ReadingLocator.Reflowable(chapterIndex = 0, charOffset = document.textOf(0).indexOf("الكتاب")),
        )
        assertThat(hit.label).isEqualTo("الفصل الأول")
        assertThat(hit.snippet.substring(hit.matchStart, hit.matchEnd)).isEqualTo("الكتاب")
    }

    @Test
    fun `an fb2 zip opens by its contained fb2 entry`() {
        val zipped = zipOf(listOf("book.fb2" to FB2_XML.asBytes()))

        val document = openReflowable(engine, zipped, displayName = "book.fb2.zip")

        assertThat(document.metadata.title).isEqualTo("كتاب الاختبار")
        assertThat(document.chapterCount).isEqualTo(3)
    }

    @Test
    fun `a zip signature opens as fb2 zip even under a plain name`() {
        val zipped = zipOf(listOf("book.fb2" to FB2_XML.asBytes()))

        val document = openReflowable(engine, zipped, displayName = "book.fb2")

        assertThat(document.metadata.title).isEqualTo("كتاب الاختبار")
    }

    @Test
    fun `a zip with no fb2 entry is corrupt`() {
        val zipped = zipOf(listOf("readme.txt" to "hello".asBytes()))

        val result = openResult(engine, zipped, displayName = "book.fb2.zip")

        assertThat(result.errorOrNull()).isInstanceOf(AppError.CorruptDocument::class.java)
    }

    @Test
    fun `bytes with no recoverable text are an empty document`() {
        val result = openResult(engine, "not a fictionbook at all".asBytes())

        assertThat(result.errorOrNull()).isEqualTo(AppError.EmptyDocument)
    }

    private companion object {
        /**
         * The standard fixture. The cover binary is the base64 of three arbitrary bytes — nothing
         * here parses an image, so the test only needs bytes it can recognise after decoding.
         */
        val COVER_BASE64: String = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))

        val FB2_XML: String = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0"
                         xmlns:l="http://www.w3.org/1999/xlink">
              <description>
                <title-info>
                  <genre>prose</genre>
                  <author>
                    <first-name>ليلى</first-name>
                    <middle-name>الوسطى</middle-name>
                    <last-name>حسين</last-name>
                  </author>
                  <book-title>كتاب الاختبار</book-title>
                  <lang>ar</lang>
                  <sequence name="سلسلة" number="2"/>
                </title-info>
                <publish-info>
                  <publisher>دار النشر</publisher>
                  <isbn>978-9933-00-000-0</isbn>
                </publish-info>
              </description>
              <body>
                <section>
                  <title><p>الفصل الأول</p></title>
                  <subtitle>مقدمة الفصل</subtitle>
                  <p>مرحبا <emphasis>بك</emphasis> في <strong>الكتاب</strong></p>
                  <p>فقرة ثانية فيها كلمة <strikethrough>محذوفة</strikethrough> و<a l:href="#note1" type="note">١</a> بعده.</p>
                  <section>
                    <title><p>قسم متداخل</p></title>
                    <p>نص القسم المتداخل عن الاختبار.</p>
                  </section>
                </section>
                <section>
                  <title><p>الفصل الثاني</p></title>
                  <p>نص الفصل الثاني.</p>
                </section>
              </body>
              <binary id="cover.jpg" content-type="image/jpeg">$COVER_BASE64</binary>
            </FictionBook>
        """.trimIndent()
    }
}
