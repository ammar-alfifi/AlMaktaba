package com.mylibrary.core.domain.knowledge

import com.mylibrary.core.domain.model.UniversalLocator

/**
 * A flashcard generated from the reader's own annotations (PLAN §2.3 "ذاكرة القراءة"):
 * select text → a card is born from *your* books, reviewed with FSRS, and every review can take
 * you back to the exact [locator] it came from.
 */
data class Flashcard(
    val id: Long = NO_ID,
    val bookId: Long,
    val locator: UniversalLocator,
    /** The prompt side: the selected text or a cloze question built from it. */
    val front: String,
    /** The answer side: the full sentence/paragraph the selection came from. */
    val back: String,
    val state: FsrsCardState = FsrsCardState(),
    val createdAtEpochMs: Long = 0L,
) {
    val isDue: Boolean get() = Fsrs.dueAtEpochMs(state) != null &&
        (Fsrs.dueAtEpochMs(state) ?: Long.MAX_VALUE) <= System.currentTimeMillis()

    /** Reviews this card now; the returned card carries the FSRS-scheduled next review. */
    fun reviewed(grade: FsrsGrade, nowEpochMs: Long): Flashcard =
        copy(state = Fsrs.review(state, grade, nowEpochMs).state)

    companion object {
        const val NO_ID: Long = 0L

        /**
         * Builds a cloze card from a selection inside its paragraph: the selection is blanked on
         * the front, the paragraph is the back. Falls back to a plain front/back pair when the
         * selection does not occur in the paragraph (different normalisation, OCR layers, …).
         */
        fun fromSelection(
            bookId: Long,
            locator: UniversalLocator,
            selectedText: String,
            paragraphText: String,
            nowEpochMs: Long = System.currentTimeMillis(),
        ): Flashcard {
            val selection = selectedText.trim()
            val paragraph = paragraphText.trim()
            val front = if (selection.isNotEmpty() && selection in paragraph) {
                paragraph.replace(selection, "…………")
            } else {
                selection
            }
            return Flashcard(
                bookId = bookId,
                locator = locator,
                front = front,
                back = paragraph.ifBlank { selection },
                createdAtEpochMs = nowEpochMs,
            )
        }
    }
}
