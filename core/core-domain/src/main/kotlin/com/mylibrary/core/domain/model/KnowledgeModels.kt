package com.mylibrary.core.domain.model

/**
 * One recognised word from an OCR pass over a scanned page.
 *
 * Coordinates are normalised to the page (0..1 on each axis) so a word survives re-rendering at a
 * different size — the same reason [UniversalLocator] stores fractions instead of pixels.
 */
data class OcrWord(
    val id: Long = NO_ID,
    val bookId: Long,
    val pageIndex: Int,
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** Recogniser confidence 0..1; low-confidence words are the ones flagged for the user. */
    val confidence: Float,
) {
    init {
        require(left in 0f..1f && top in 0f..1f && right in 0f..1f && bottom in 0f..1f) {
            "OCR word bounds must be normalised 0..1"
        }
        require(right >= left && bottom >= top) { "OCR word bounds are inverted" }
    }

    /** True when the recogniser itself doubts this word (see PLAN Phase 4.1, "إبراز مواضع الشك"). */
    val isUncertain: Boolean get() = confidence < UNCERTAIN_THRESHOLD

    companion object {
        const val NO_ID: Long = 0L
        const val UNCERTAIN_THRESHOLD = 0.6f
    }
}

/** One pen point of an [InkStroke], in page-normalised 0..1 coordinates. */
data class InkPoint(val x: Float, val y: Float)

/**
 * A freehand pen stroke over one page, stored as data — never burned into the page image.
 *
 * Keeping strokes as points (not pixels) is what lets them zoom, sync and be erased without
 * touching the underlying document.
 */
data class InkStroke(
    val id: Long = NO_ID,
    val bookId: Long,
    val pageIndex: Int,
    val points: List<InkPoint>,
    val colorArgb: Int,
    val widthNormalized: Float = 0.004f,
    val createdAtEpochMs: Long = 0L,
) {
    companion object {
        const val NO_ID: Long = 0L
    }
}

/**
 * A searchable bubble region of a comic page, shared by bubble zoom, guided view and the
 * "bubble tour". The ONNX detector (Phase 4.3) is one producer; the heuristic detector is
 * another — consumers only see these normalised boxes plus a reading-order index.
 */
data class BubbleRegion(
    val id: String,
    val pageIndex: Int,
    /** Reading order within the page (RTL-aware for manga): 0 is read first. */
    val readingOrder: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** Detector confidence 0..1, when the producer supplies one. */
    val confidence: Float? = null,
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun containsNormalized(x: Float, y: Float): Boolean =
        x in left..right && y in top..bottom
}
