package com.mylibrary.format.fb2

import com.google.common.truth.Truth.assertThat
import com.mylibrary.core.common.AppResult
import com.mylibrary.core.common.errorOrNull
import com.mylibrary.core.common.getOrNull
import com.mylibrary.core.domain.engine.DocumentSource
import com.mylibrary.core.domain.engine.OpenDocument
import com.mylibrary.core.domain.engine.ReflowableDocument
import com.mylibrary.core.domain.model.BookFormat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking

/**
 * A [DocumentSource] over bytes held in memory, which is what a `content://` URI ends up as.
 *
 * The engines only ever see this interface, so no test needs a file, a `Uri` or a
 * `ContentResolver`; and because both engines read sequentially, [openChannel] simply refuses —
 * exactly the refusal the EPUB tests' fake makes.
 */
internal class FakeDocumentSource(
    private val bytes: ByteArray,
    override val displayName: String = "book.fb2",
    override val format: BookFormat = BookFormat.FB2,
    override val mimeType: String = "application/x-fictionbook+xml",
) : DocumentSource {

    override val id: String = "test:$displayName"
    override val sizeBytes: Long = bytes.size.toLong()

    override fun openStream(): InputStream = ByteArrayInputStream(bytes)

    override fun openChannel(): SeekableByteChannel =
        throw UnsupportedOperationException("FB2 and DOCX are read sequentially; there is no random access")
}

/** Writes a zip in memory, the way an FB2.zip or a DOCX package is laid out. */
internal fun zipOf(entries: List<Pair<String, ByteArray>>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, content) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(content)
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}

internal fun String.asBytes(): ByteArray = toByteArray(Charsets.UTF_8)

/** Opens [bytes] with [engine] and asserts success, handing back the reflowable document. */
internal fun openReflowable(
    engine: Fb2Engine,
    bytes: ByteArray,
    displayName: String = "book.fb2",
): ReflowableDocument {
    val result = runBlocking {
        engine.open(FakeDocumentSource(bytes, displayName = displayName, format = BookFormat.FB2))
    }
    assertThat(result.errorOrNull()).isNull()
    return result.getOrNull() as ReflowableDocument
}

/** Opens [bytes] with [engine] and asserts success, handing back the reflowable document. */
internal fun openReflowable(
    engine: DocxEngine,
    bytes: ByteArray,
): ReflowableDocument {
    val result = runBlocking {
        engine.open(
            FakeDocumentSource(
                bytes,
                displayName = "book.docx",
                format = BookFormat.DOCX,
                mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            ),
        )
    }
    assertThat(result.errorOrNull()).isNull()
    return result.getOrNull() as ReflowableDocument
}

/** The raw result of opening [bytes] with [engine], for the tests that expect a failure. */
internal fun openResult(
    engine: Fb2Engine,
    bytes: ByteArray,
    displayName: String = "book.fb2",
): AppResult<OpenDocument> = runBlocking {
    engine.open(FakeDocumentSource(bytes, displayName = displayName, format = BookFormat.FB2))
}

/** The raw result of opening [bytes] with [engine], for the tests that expect a failure. */
internal fun openResult(
    engine: DocxEngine,
    bytes: ByteArray,
): AppResult<OpenDocument> = runBlocking {
    engine.open(
        FakeDocumentSource(
            bytes,
            displayName = "book.docx",
            format = BookFormat.DOCX,
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        ),
    )
}

internal fun ReflowableDocument.textOf(index: Int): String = runBlocking { chapterText(index) }

internal fun ReflowableDocument.htmlOf(index: Int): String = runBlocking { chapterHtml(index) }
