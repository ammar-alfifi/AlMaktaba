package com.mylibrary.core.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.mylibrary.core.data.local.entity.BookMetaEntity
import com.mylibrary.core.data.local.entity.EditionEntity
import com.mylibrary.core.data.local.entity.FlashcardEntity
import com.mylibrary.core.data.local.entity.InkStrokeEntity
import com.mylibrary.core.data.local.entity.OcrWordEntity
import com.mylibrary.core.data.local.entity.ReaderProfileEntity
import com.mylibrary.core.data.local.entity.ReadingSessionEntity
import com.mylibrary.core.data.local.entity.SyncOpEntity
import com.mylibrary.core.data.local.entity.WorkEntity
import kotlinx.coroutines.flow.Flow

/** Reader-profile overrides, keyed by their unique scope. */
@Dao
interface ReaderProfileDao {

    @Query("SELECT * FROM reader_profiles WHERE scopeKey = :scopeKey LIMIT 1")
    fun observeByScope(scopeKey: String): Flow<ReaderProfileEntity?>

    @Query("SELECT * FROM reader_profiles WHERE scopeKey IN (:scopeKeys)")
    fun observeByScopes(scopeKeys: List<String>): Flow<List<ReaderProfileEntity>>

    @Query("SELECT * FROM reader_profiles")
    fun observeAll(): Flow<List<ReaderProfileEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: ReaderProfileEntity): Long

    @Delete
    suspend fun delete(profile: ReaderProfileEntity)
}

/** Reading sittings, for the local statistics. */
@Dao
interface ReadingSessionDao {

    @Query("SELECT * FROM reading_sessions ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<ReadingSessionEntity>>

    @Query("SELECT * FROM reading_sessions WHERE bookId = :bookId ORDER BY startedAt DESC")
    fun observeForBook(bookId: Long): Flow<List<ReadingSessionEntity>>

    @Query("SELECT * FROM reading_sessions WHERE endedAt IS NULL ORDER BY startedAt DESC LIMIT 1")
    suspend fun latestOpen(): ReadingSessionEntity?

    @Query("SELECT * FROM reading_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getById(sessionId: Long): ReadingSessionEntity?

    @Insert
    suspend fun insert(session: ReadingSessionEntity): Long

    @Update
    suspend fun update(session: ReadingSessionEntity)
}

/** The append-only sync operation log. */
@Dao
interface SyncOpDao {

    @Query("SELECT * FROM sync_ops ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<SyncOpEntity>>

    @Query("SELECT * FROM sync_ops WHERE targetKey = :targetKey ORDER BY createdAt ASC")
    suspend fun forTarget(targetKey: String): List<SyncOpEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(op: SyncOpEntity): Long

    @Query("DELETE FROM sync_ops WHERE createdAt < :olderThan")
    suspend fun deleteOlderThan(olderThan: Long)
}

/** Works, editions and per-file metadata. */
@Dao
interface WorkDao {

    @Query("SELECT * FROM works")
    fun observeWorks(): Flow<List<WorkEntity>>

    @Query("SELECT * FROM works WHERE id = :workId LIMIT 1")
    suspend fun getWork(workId: Long): WorkEntity?

    @Insert
    suspend fun insertWork(work: WorkEntity): Long

    @Update
    suspend fun updateWork(work: WorkEntity)

    @Query("SELECT * FROM editions WHERE workId = :workId")
    suspend fun editionsOf(workId: Long): List<EditionEntity>

    @Insert
    suspend fun insertEdition(edition: EditionEntity): Long

    @Query("SELECT * FROM book_meta WHERE bookId = :bookId LIMIT 1")
    suspend fun getBookMeta(bookId: Long): BookMetaEntity?

    @Query("SELECT * FROM book_meta")
    suspend fun allBookMeta(): List<BookMetaEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBookMeta(meta: BookMetaEntity)
}

/** OCR word layers over scanned pages. */
@Dao
interface OcrWordDao {

    @Query("SELECT * FROM ocr_words WHERE bookId = :bookId AND pageIndex = :pageIndex ORDER BY left, top")
    fun observePage(bookId: Long, pageIndex: Int): Flow<List<OcrWordEntity>>

    @Query("SELECT * FROM ocr_words WHERE bookId = :bookId ORDER BY pageIndex, left, top")
    suspend fun forBook(bookId: Long): List<OcrWordEntity>

    @Insert
    suspend fun insertWords(words: List<OcrWordEntity>)

    @Query("DELETE FROM ocr_words WHERE bookId = :bookId AND pageIndex = :pageIndex")
    suspend fun deletePage(bookId: Long, pageIndex: Int)
}

/** Pen strokes over pages. */
@Dao
interface InkStrokeDao {

    @Query("SELECT * FROM ink_strokes WHERE bookId = :bookId AND pageIndex = :pageIndex ORDER BY createdAt")
    fun observePage(bookId: Long, pageIndex: Int): Flow<List<InkStrokeEntity>>

    @Query("SELECT * FROM ink_strokes WHERE bookId = :bookId ORDER BY pageIndex, createdAt")
    suspend fun forBook(bookId: Long): List<InkStrokeEntity>

    @Insert
    suspend fun insert(stroke: InkStrokeEntity): Long

    @Delete
    suspend fun delete(stroke: InkStrokeEntity)
}

/** Flashcards and their FSRS scheduling state. */
@Dao
interface FlashcardDao {

    @Query("SELECT * FROM flashcards WHERE bookId = :bookId ORDER BY createdAt DESC")
    fun observeForBook(bookId: Long): Flow<List<FlashcardEntity>>

    @Query(
        "SELECT * FROM flashcards " +
            "WHERE lastReviewedAt IS NULL " +
            "OR lastReviewedAt + CAST(scheduledDays * 86400000 AS INTEGER) <= :nowEpochMs " +
            "ORDER BY lastReviewedAt ASC",
    )
    fun observeDue(nowEpochMs: Long): Flow<List<FlashcardEntity>>

    @Query("SELECT COUNT(*) FROM flashcards")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM flashcards WHERE id = :cardId LIMIT 1")
    suspend fun getById(cardId: Long): FlashcardEntity?

    @Insert
    suspend fun insert(card: FlashcardEntity): Long

    @Update
    suspend fun update(card: FlashcardEntity)

    @Delete
    suspend fun delete(card: FlashcardEntity)
}
