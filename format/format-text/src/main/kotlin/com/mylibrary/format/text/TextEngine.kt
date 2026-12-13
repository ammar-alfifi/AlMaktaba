package com.mylibrary.format.text

import com.mylibrary.core.common.AppError
import com.mylibrary.core.common.AppResult
import com.mylibrary.core.domain.engine.DocumentEngine
import com.mylibrary.core.domain.engine.DocumentSource
import com.mylibrary.core.domain.engine.OpenDocument
import com.mylibrary.core.domain.model.BookFormat
import com.mylibrary.core.domain.model.DocumentMetadata
import com.mylibrary.format.text.internal.ChapterIndex
import com.mylibrary.format.text.internal.PlainTextDecoder
import com.mylibrary.format.text.internal.TextImportFixer
import com.mylibrary.format.text.internal.sampledCensus
import java.nio.charset.Charset
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Decodes `.txt` books.
 *
 * Everything this engine does happens in [open]: the file is read once, its encoding is worked out,
 * it is decoded into one string and indexed into chapters. That shape is a consequence of what a TXT
 * file is — a stream of characters with no structure to seek to — and it is why an opened TXT
 * document holds no file handle and cannot fail later. The alternative, re-reading and re-decoding
 * the file per chapter, would spend the decode again on every page turn and still could not answer a
 * search without walking the whole file.
 *
 * The hard part is not the reading, it is the *encoding*: a TXT file does not say what it is, and
 * guessing wrong turns an entire Arabic novel into mojibake. See
 * [com.mylibrary.format.text.internal.TextCharsetDetector] for how the guess is made — and for why
 * `juniversalchardet` on its own is not enough for Arabic.
 *
 * Stateless and thread-safe: one instance can be shared, and every [open] returns an independent
 * [PlainTextDocument].
 */
class TextEngine(
    /**
     * Per-file manual charset override, keyed by [DocumentSource.id] (the book's URI).
     *
     * The stored override lives in Room (`book_meta.charsetOverride`); the data layer supplies
     * it through this hook because an engine must stay synchronous at open time. The default
     * (no overrides) keeps every existing construction working.
     */
    private val charsetOverrideFor: (sourceId: String) -> Charset? = { null },
    /**
     * Optional user text-cleaning chain (Legado-style regex rules, PLAN 1.4), applied at import
     * after charset repair when the data layer supplies one. `null` (default) keeps the plain
     * decode; the rules themselves live in `:core:core-domain` and are unit-tested there.
     */
    private val textCleanRulesFor: (sourceId: String) -> ((String) -> String)? = { null },
) : DocumentEngine {

    override fun supports(format: BookFormat): Boolean = format == BookFormat.TXT

    /**
     * Reads and decodes [source].
     *
     * @param password ignored. TXT has no encryption and no password-protected variant; the parameter
     *   exists because the reader prompts for a password before it knows which engine will open the
     *   file.
     *
     * Never throws: every failure is mapped to an [AppError] the presentation layer can put into
     * words, including the ones a decoder would normally let escape — a revoked URI grant arrives as
     * an [IOException] and becomes [AppError.FileAccess], a file whose bytes are not text in any
     * charset becomes [AppError.EmptyDocument], and a book too large for the heap becomes
     * [AppError.OutOfMemory] rather than an `OutOfMemoryError` that would take the process down.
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
                val decoded = source.openStream().use { stream ->
                    PlainTextDecoder.decode(stream, source.sizeBytes, charsetOverrideFor(source.id))
                }
                // Import repairs (mojibake, Arabic-Indic digits) run once here so that chapter
                // offsets, search and saved positions all describe the repaired text.
                val repairedText = TextImportFixer.fix(decoded.text)
                    .let { text -> textCleanRulesFor(source.id)?.invoke(text) ?: text }

                // Blank is as empty as empty: a file of nothing but line breaks has no chapter to
                // show, and reporting it as a one-chapter book would open the reader on a white page.
                if (repairedText.isBlank() || decoded.isUndecodable) {
                    return@withContext AppResult.Failure(AppError.EmptyDocument)
                }

                val chapters = ChapterIndex.of(repairedText)
                if (chapters.count == 0) {
                    return@withContext AppResult.Failure(AppError.EmptyDocument)
                }

                AppResult.Success(
                    PlainTextDocument(
                        // No title: the file name the user chose the book by is a better name than
                        // anything that could be parsed out of the first line of the text, and the
                        // caller already falls back to it. The language is inferred from the script
                        // the text is written in, which is the reader's cue for a default direction.
                        metadata = DocumentMetadata(language = sampledCensus(repairedText).languageTag),
                        charsetName = decoded.charset.name(),
                        chapters = chapters,
                        text = repairedText,
                    ),
                )
            } catch (cancellation: CancellationException) {
                // Cancellation is control flow, not a failure: the reader left the screen.
                throw cancellation
            } catch (io: IOException) {
                AppResult.Failure(AppError.FileAccess(io.message))
            } catch (outOfMemory: OutOfMemoryError) {
                // A book larger than the heap is an outcome the UI has words for.
                AppResult.Failure(AppError.OutOfMemory)
            } catch (error: Throwable) {
                AppResult.Failure(AppError.Unexpected(error))
            }
        }
}
