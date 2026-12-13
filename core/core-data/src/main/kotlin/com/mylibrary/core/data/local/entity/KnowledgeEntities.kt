package com.mylibrary.core.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The Phase-1 knowledge/sync tables (database v4).
 *
 * Same rules as the older entities: primitive/String columns only, enums stored by name, and
 * child tables carry a cascading foreign key to `books` so deleting a book deletes its
 * profiles/sessions/cards with it. Loose associations (works, editions) deliberately have no
 * foreign key — see `Migrations.kt` for why rebuilding a parent table is never an option here.
 */

/** A sparse reader-settings override for one scope (`book:<id>` / `format:<NAME>` / `global`). */
@Entity(
    tableName = "reader_profiles",
    indices = [Index(value = ["scopeKey"], unique = true)],
)
data class ReaderProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scopeKey: String,
    val fontScale: Float? = null,
    val lineHeightScale: Float? = null,
    val marginScale: Float? = null,
    val paragraphSpacingScale: Float? = null,
    val firstLineIndent: Boolean? = null,
    val textAlign: String? = null,
    val pageTurnEffect: String? = null,
    val readingDirection: String? = null,
    val tapToTurnPages: Boolean? = null,
    val autoWarmth: Boolean? = null,
    /** Gesture bindings encoded `GESTURE=ACTION;…`; empty string means "all defaults". */
    val gestureBindings: String = "",
)

/** One reading sitting. See the domain `ReadingSession`. */
@Entity(
    tableName = "reading_sessions",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookId"]), Index(value = ["startedAt"])],
)
data class ReadingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val startedAt: Long,
    val endedAt: Long? = null,
    val unitsRead: Int = 0,
    val fractionRead: Float = 0f,
)

/**
 * One append-only sync operation. [hlc] is the `HlcTimestamp.toString()` form; ordering is done
 * in Kotlin (`SyncMerge`), not SQL, because HLC comparison is lexicographic per component.
 */
@Entity(
    tableName = "sync_ops",
    indices = [
        Index(value = ["opId"], unique = true),
        Index(value = ["targetKey"]),
    ],
)
data class SyncOpEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val opId: String,
    val hlc: String,
    val kind: String,
    val targetKey: String,
    val payload: String,
    val tombstone: Boolean = false,
    val createdAt: Long,
)

/**
 * A merged work. [creators] encodes `name␟ROLE␞…` (unit/record separators, which cannot occur
 * in names), [subjects] joins with newline, [identifiers] is `SCHEME:value` lines.
 */
@Entity(tableName = "works")
data class WorkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val titleSource: String,
    val titleConfidence: Float,
    val creators: String = "",
    val series: String? = null,
    val seriesIndex: Float? = null,
    val language: String? = null,
    val subjects: String = "",
    val identifiers: String = "",
)

/** One edition of a work; [workId] is a loose reference (no FK) on purpose. */
@Entity(
    tableName = "editions",
    indices = [Index(value = ["workId"])],
)
data class EditionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workId: Long? = null,
    val publisher: String? = null,
    val year: Int? = null,
    val contentCount: Int? = null,
    val editionLanguage: String? = null,
    val source: String,
    val confidence: Float,
)

/** Per-file extras that do not belong on the flat book row: fingerprints and encoding override. */
@Entity(
    tableName = "book_meta",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["workId"])],
)
data class BookMetaEntity(
    @PrimaryKey val bookId: Long,
    val sha256: String? = null,
    val sampleFingerprint: String? = null,
    val charsetOverride: String? = null,
    val workId: Long? = null,
    val editionId: Long? = null,
)

/** One OCR word of a scanned page, bounds normalised 0..1. */
@Entity(
    tableName = "ocr_words",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookId", "pageIndex"])],
)
data class OcrWordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val pageIndex: Int,
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val confidence: Float,
)

/** One pen stroke; [points] encodes `x,y;x,y;…` in page-normalised coordinates. */
@Entity(
    tableName = "ink_strokes",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookId"])],
)
data class InkStrokeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val pageIndex: Int,
    val points: String,
    val colorArgb: Int,
    val widthNormalized: Float,
    val createdAt: Long,
)

/** A flashcard born from a selection, scheduled by FSRS. [locator] is `UniversalLocator.encoded()`. */
@Entity(
    tableName = "flashcards",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookId"]), Index(value = ["lastReviewedAt"])],
)
data class FlashcardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val locator: String,
    val front: String,
    val back: String,
    val stability: Float,
    val difficulty: Float,
    val elapsedDays: Float,
    val scheduledDays: Float,
    val reps: Int,
    val lapses: Int,
    val lastReviewedAt: Long? = null,
    val createdAt: Long,
)
