package com.mylibrary.core.data.repository

import com.mylibrary.core.common.DispatcherProvider
import com.mylibrary.core.data.local.dao.FlashcardDao
import com.mylibrary.core.data.local.dao.InkStrokeDao
import com.mylibrary.core.data.local.dao.OcrWordDao
import com.mylibrary.core.data.local.dao.ReaderProfileDao
import com.mylibrary.core.data.local.dao.ReadingSessionDao
import com.mylibrary.core.data.local.dao.SyncOpDao
import com.mylibrary.core.data.local.dao.WorkDao
import com.mylibrary.core.data.local.mergeProfiles
import com.mylibrary.core.data.local.toDomain
import com.mylibrary.core.data.local.toEntity
import com.mylibrary.core.domain.knowledge.Flashcard
import com.mylibrary.core.domain.knowledge.FsrsGrade
import com.mylibrary.core.domain.knowledge.SyncMerge
import com.mylibrary.core.domain.knowledge.SyncOp
import com.mylibrary.core.domain.model.BookFormat
import com.mylibrary.core.domain.model.Edition
import com.mylibrary.core.domain.model.EditionFile
import com.mylibrary.core.domain.model.InkStroke
import com.mylibrary.core.domain.model.OcrWord
import com.mylibrary.core.domain.model.ReaderProfile
import com.mylibrary.core.domain.model.ReadingSession
import com.mylibrary.core.domain.model.Work
import com.mylibrary.core.domain.repository.FlashcardRepository
import com.mylibrary.core.domain.repository.InkRepository
import com.mylibrary.core.domain.repository.OcrRepository
import com.mylibrary.core.domain.repository.ReaderProfileRepository
import com.mylibrary.core.domain.repository.ReadingSessionRepository
import com.mylibrary.core.domain.repository.SyncOpRepository
import com.mylibrary.core.domain.repository.WorkRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The v4 knowledge repositories. Same shape as the older implementations: Room on IO, domain
 * models across the boundary, mappers in `local` doing the translation.
 */

@Singleton
class ReaderProfileRepositoryImpl @Inject constructor(
    private val dao: ReaderProfileDao,
    private val dispatchers: DispatcherProvider,
) : ReaderProfileRepository {

    override fun observeProfile(scopeKey: String): Flow<ReaderProfile?> =
        dao.observeByScope(scopeKey).map { it?.toDomain() }.flowOn(dispatchers.io)

    override fun observeEffectiveProfile(bookId: Long, format: BookFormat): Flow<ReaderProfile?> {
        val bookFlow = dao.observeByScope(ReaderProfile.bookScope(bookId))
        val formatFlow = dao.observeByScope(ReaderProfile.formatScope(format))
        return combine(bookFlow, formatFlow) { book, formatProfile ->
            mergeProfiles(formatProfile?.toDomain(), book?.toDomain())
        }.flowOn(dispatchers.io)
    }

    override suspend fun saveProfile(profile: ReaderProfile) {
        withContext(dispatchers.io) { dao.upsert(profile.toEntity()) }
    }

    override suspend fun deleteProfile(scopeKey: String) {
        withContext(dispatchers.io) {
            dao.observeByScope(scopeKey).first()?.let { dao.delete(it) }
        }
    }
}

@Singleton
class ReadingSessionRepositoryImpl @Inject constructor(
    private val dao: ReadingSessionDao,
    private val dispatchers: DispatcherProvider,
) : ReadingSessionRepository {

    override fun observeSessions(): Flow<List<ReadingSession>> =
        dao.observeAll().map { rows -> rows.map { it.toDomain() } }.flowOn(dispatchers.io)

    override fun observeSessionsForBook(bookId: Long): Flow<List<ReadingSession>> =
        dao.observeForBook(bookId).map { rows -> rows.map { it.toDomain() } }.flowOn(dispatchers.io)

    override suspend fun beginSession(bookId: Long, startedAtEpochMs: Long): Long =
        withContext(dispatchers.io) {
            dao.insert(
                com.mylibrary.core.data.local.entity.ReadingSessionEntity(
                    bookId = bookId,
                    startedAt = startedAtEpochMs,
                ),
            )
        }

    override suspend fun endSession(
        sessionId: Long,
        endedAtEpochMs: Long,
        unitsRead: Int,
        fractionRead: Float,
    ) {
        withContext(dispatchers.io) {
            val current = dao.getById(sessionId) ?: return@withContext
            dao.update(
                current.copy(
                    endedAt = endedAtEpochMs,
                    unitsRead = unitsRead.coerceAtLeast(0),
                    fractionRead = fractionRead.coerceIn(0f, 1f),
                ),
            )
        }
    }
}

@Singleton
class SyncOpRepositoryImpl @Inject constructor(
    private val dao: SyncOpDao,
    private val dispatchers: DispatcherProvider,
) : SyncOpRepository {

    override fun observeOps(): Flow<List<SyncOp>> =
        dao.observeAll().map { rows -> rows.mapNotNull { it.toDomain() } }.flowOn(dispatchers.io)

    override suspend fun opsFor(targetKey: String): List<SyncOp> =
        withContext(dispatchers.io) { dao.forTarget(targetKey).mapNotNull { it.toDomain() } }

    override suspend fun append(op: SyncOp): Boolean =
        withContext(dispatchers.io) { dao.insert(op.toEntity()) >= 0L }

    override suspend fun latestPerTarget(): Map<String, SyncOp> =
        withContext(dispatchers.io) {
            val ops = dao.observeAll().first()
                .mapNotNull { it.toDomain() }
            SyncMerge.latestPerTarget(ops)
        }
}

@Singleton
class WorkRepositoryImpl @Inject constructor(
    private val dao: WorkDao,
    private val dispatchers: DispatcherProvider,
) : WorkRepository {

    override fun observeWorks(): Flow<List<Work>> =
        dao.observeWorks().map { rows -> rows.map { it.toDomain() } }.flowOn(dispatchers.io)

    override suspend fun saveWork(work: Work): Long = withContext(dispatchers.io) {
        if (work.id == Work.NO_ID) dao.insertWork(work.toEntity())
        else {
            dao.updateWork(work.toEntity()); work.id
        }
    }

    override suspend fun editionsOf(workId: Long): List<Edition> =
        withContext(dispatchers.io) { dao.editionsOf(workId).map { it.toDomain() } }

    override suspend fun saveEdition(edition: Edition): Long =
        withContext(dispatchers.io) { dao.insertEdition(edition.toEntity()) }

    override suspend fun metaForBook(bookId: Long): EditionFile? =
        withContext(dispatchers.io) { dao.getBookMeta(bookId)?.toDomain() }

    override suspend fun saveMeta(meta: EditionFile) {
        withContext(dispatchers.io) { dao.upsertBookMeta(meta.toEntity()) }
    }
}

@Singleton
class OcrRepositoryImpl @Inject constructor(
    private val dao: OcrWordDao,
    private val dispatchers: DispatcherProvider,
) : OcrRepository {

    override fun observeWords(bookId: Long, pageIndex: Int): Flow<List<OcrWord>> =
        dao.observePage(bookId, pageIndex)
            .map { rows -> rows.map { it.toDomain() } }
            .flowOn(dispatchers.io)

    override suspend fun wordsForBook(bookId: Long): List<OcrWord> =
        withContext(dispatchers.io) { dao.forBook(bookId).map { it.toDomain() } }

    override suspend fun replacePageWords(bookId: Long, pageIndex: Int, words: List<OcrWord>) {
        withContext(dispatchers.io) {
            dao.deletePage(bookId, pageIndex)
            if (words.isNotEmpty()) dao.insertWords(words.map { it.toEntity() })
        }
    }
}

@Singleton
class InkRepositoryImpl @Inject constructor(
    private val dao: InkStrokeDao,
    private val dispatchers: DispatcherProvider,
) : InkRepository {

    override fun observeStrokes(bookId: Long, pageIndex: Int): Flow<List<InkStroke>> =
        dao.observePage(bookId, pageIndex)
            .map { rows -> rows.map { it.toDomain() } }
            .flowOn(dispatchers.io)

    override suspend fun strokesForBook(bookId: Long): List<InkStroke> =
        withContext(dispatchers.io) { dao.forBook(bookId).map { it.toDomain() } }

    override suspend fun addStroke(stroke: InkStroke): Long =
        withContext(dispatchers.io) { dao.insert(stroke.toEntity()) }

    override suspend fun deleteStroke(stroke: InkStroke) {
        withContext(dispatchers.io) { dao.delete(stroke.toEntity()) }
    }
}

@Singleton
class FlashcardRepositoryImpl @Inject constructor(
    private val dao: FlashcardDao,
    private val dispatchers: DispatcherProvider,
) : FlashcardRepository {

    override fun observeForBook(bookId: Long): Flow<List<Flashcard>> =
        dao.observeForBook(bookId)
            .map { rows -> rows.map { it.toDomain() } }
            .flowOn(dispatchers.io)

    override fun observeDueCount(): Flow<Int> =
        dao.observeDue(System.currentTimeMillis())
            .map { it.size }
            .flowOn(dispatchers.io)

    override suspend fun addCard(card: Flashcard): Long =
        withContext(dispatchers.io) { dao.insert(card.toEntity()) }

    override suspend fun reviewCard(cardId: Long, grade: FsrsGrade, nowEpochMs: Long) {
        withContext(dispatchers.io) {
            val entity = dao.getById(cardId) ?: return@withContext
            dao.update(entity.toDomain().reviewed(grade, nowEpochMs).toEntity())
        }
    }

    override suspend fun deleteCard(card: Flashcard) {
        withContext(dispatchers.io) { dao.delete(card.toEntity()) }
    }
}
