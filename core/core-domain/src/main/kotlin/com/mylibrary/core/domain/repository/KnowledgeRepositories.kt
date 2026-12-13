package com.mylibrary.core.domain.repository

import com.mylibrary.core.domain.knowledge.Flashcard
import com.mylibrary.core.domain.knowledge.FsrsGrade
import com.mylibrary.core.domain.knowledge.SyncOp
import com.mylibrary.core.domain.model.BookFormat
import com.mylibrary.core.domain.model.Edition
import com.mylibrary.core.domain.model.EditionFile
import com.mylibrary.core.domain.model.InkStroke
import com.mylibrary.core.domain.model.OcrWord
import com.mylibrary.core.domain.model.ReaderProfile
import com.mylibrary.core.domain.model.ReadingSession
import com.mylibrary.core.domain.model.Work
import kotlinx.coroutines.flow.Flow

/** Per-book/per-format reader profiles. */
interface ReaderProfileRepository {

    fun observeProfile(scopeKey: String): Flow<ReaderProfile?>

    /**
     * The profile effective for [bookId] reading a [format] book: the book's own profile merged
     * over its format's profile (book fields win where set). `null` when neither exists.
     */
    fun observeEffectiveProfile(bookId: Long, format: BookFormat): Flow<ReaderProfile?>

    suspend fun saveProfile(profile: ReaderProfile)

    suspend fun deleteProfile(scopeKey: String)
}

/** Local reading-session statistics (no network, no account — on-device only). */
interface ReadingSessionRepository {

    fun observeSessions(): Flow<List<ReadingSession>>

    fun observeSessionsForBook(bookId: Long): Flow<List<ReadingSession>>

    /** Opens a sitting; returns its row id. */
    suspend fun beginSession(bookId: Long, startedAtEpochMs: Long): Long

    /** Closes a sitting with what was covered during it. */
    suspend fun endSession(sessionId: Long, endedAtEpochMs: Long, unitsRead: Int, fractionRead: Float)
}

/** The append-only sync operation log. */
interface SyncOpRepository {

    fun observeOps(): Flow<List<SyncOp>>

    suspend fun opsFor(targetKey: String): List<SyncOp>

    /** Appends [op]; `false` when an op with the same id already exists (idempotent retry). */
    suspend fun append(op: SyncOp): Boolean

    /** The winning op per target (greatest HLC), tombstones included. */
    suspend fun latestPerTarget(): Map<String, SyncOp>
}

/** Works, editions and per-file metadata layered over the flat book rows. */
interface WorkRepository {

    fun observeWorks(): Flow<List<Work>>

    suspend fun saveWork(work: Work): Long

    suspend fun editionsOf(workId: Long): List<Edition>

    suspend fun saveEdition(edition: Edition): Long

    /** Per-file extras (fingerprints, charset override, work/edition links) for [bookId]. */
    suspend fun metaForBook(bookId: Long): EditionFile?

    suspend fun saveMeta(meta: EditionFile)
}

/** OCR word layers persisted for scanned books. */
interface OcrRepository {

    fun observeWords(bookId: Long, pageIndex: Int): Flow<List<OcrWord>>

    suspend fun wordsForBook(bookId: Long): List<OcrWord>

    /** Replaces one page's layer wholesale (a re-OCR must not duplicate words). */
    suspend fun replacePageWords(bookId: Long, pageIndex: Int, words: List<OcrWord>)
}

/** Pen strokes over pages. */
interface InkRepository {

    fun observeStrokes(bookId: Long, pageIndex: Int): Flow<List<InkStroke>>

    suspend fun strokesForBook(bookId: Long): List<InkStroke>

    suspend fun addStroke(stroke: InkStroke): Long

    suspend fun deleteStroke(stroke: InkStroke)
}

/** Flashcards generated from the reader's own selections, scheduled by FSRS. */
interface FlashcardRepository {

    fun observeForBook(bookId: Long): Flow<List<Flashcard>>

    fun observeDueCount(): Flow<Int>

    suspend fun addCard(card: Flashcard): Long

    suspend fun reviewCard(cardId: Long, grade: FsrsGrade, nowEpochMs: Long)

    suspend fun deleteCard(card: Flashcard)
}
