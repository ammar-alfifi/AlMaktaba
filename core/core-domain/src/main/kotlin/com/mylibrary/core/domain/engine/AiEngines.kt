package com.mylibrary.core.domain.engine

import com.mylibrary.core.common.AppError
import com.mylibrary.core.common.AppResult
import com.mylibrary.core.domain.model.OcrWord
import com.mylibrary.core.domain.model.PageImage

/**
 * Contracts for the optional intelligence layer (PLAN Phase 4): OCR, speech and on-device AI.
 *
 * Every contract starts here in `:core:core-domain` as a pure interface (PLAN §1.2), gets a NoOp
 * implementation bound in the base app, and gets a real implementation only when its Spike gate
 * passes — in `:app-personal`, never in the no-network core. A NoOp reports
 * [AppError.DecoderUnavailable] rather than throwing or faking a result, so "not available on
 * this device/build" is a first-class outcome callers can explain to the user.
 */

/** A page handed to OCR: pixels plus the page index they belong to. */
data class OcrPageRequest(
    val bookId: Long,
    val pageIndex: Int,
    val image: PageImage,
    /** BCP-47 hint (`ar`); OCR models are language-specific, unlike the reader. */
    val languageTag: String = "ar",
)

/** The OCR contract. Implementations store nothing; persistence is the caller's Room layer. */
interface OcrEngine {
    val name: String

    /** True when a model for [languageTag] is present and usable on this device. */
    fun isAvailable(languageTag: String): Boolean

    suspend fun recognize(request: OcrPageRequest): AppResult<List<OcrWord>>
}

/** The `:app` binding: OCR is a personal-build feature (Spike S7), so the core says so plainly. */
object NoOpOcrEngine : OcrEngine {
    override val name: String = "noop-ocr"
    override fun isAvailable(languageTag: String): Boolean = false
    override suspend fun recognize(request: OcrPageRequest): AppResult<List<OcrWord>> =
        AppResult.Failure(AppError.DecoderUnavailable("ocr", "OCR is not available in this build"))
}

/** A voice the speech engine can speak with. [speakerKey] groups utterances for cast assignment. */
data class SpeechVoice(
    val id: String,
    val displayName: String,
    val languageTag: String,
    val isBundledModel: Boolean = false,
)

/** Who speaks a stretch of text: a resolved speaker name, or narration. */
data class SpeechSegment(
    val text: String,
    val speaker: String? = null,
)

/** The speech contract: platform TTS in the core, downloadable neural voices in personal builds. */
interface SpeechEngine {
    val name: String
    fun isAvailable(): Boolean
    fun availableVoices(): List<SpeechVoice>

    /** Speaks [segments] in order, assigning voices by speaker when the engine supports casts. */
    suspend fun speak(segments: List<SpeechSegment>): AppResult<Unit>
    fun stop()
}

/**
 * The on-device AI contract (explain / summarise / classify / embed).
 *
 * Embeddings are the load-bearing capability: semantic search and "ask your book" stand on them,
 * and Spike S10 decides whether they beat the lexical search this app already ships.
 */
interface AiEngine {
    val name: String
    fun isAvailable(): Boolean

    suspend fun explain(text: String, context: String): AppResult<String>
    suspend fun summarize(text: String): AppResult<String>
    suspend fun classify(text: String): AppResult<List<String>>

    /** Dense embedding vectors, one per input. `null` entries mean "could not embed". */
    suspend fun embed(texts: List<String>): AppResult<List<FloatArray?>>
}

/** The `:app` binding until a Spike (S9/S10) promotes a real model into the personal build. */
object NoOpAiEngine : AiEngine {
    override val name: String = "noop-ai"
    override fun isAvailable(): Boolean = false
    override suspend fun explain(text: String, context: String): AppResult<String> =
        AppResult.Failure(AppError.DecoderUnavailable("ai", "On-device AI is not available in this build"))
    override suspend fun summarize(text: String): AppResult<String> =
        AppResult.Failure(AppError.DecoderUnavailable("ai", "On-device AI is not available in this build"))
    override suspend fun classify(text: String): AppResult<List<String>> =
        AppResult.Failure(AppError.DecoderUnavailable("ai", "On-device AI is not available in this build"))
    override suspend fun embed(texts: List<String>): AppResult<List<FloatArray?>> =
        AppResult.Failure(AppError.DecoderUnavailable("ai", "On-device AI is not available in this build"))
}
