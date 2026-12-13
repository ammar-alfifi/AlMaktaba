package com.mylibrary.core.data.backup

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mylibrary.core.common.DispatcherProvider
import com.mylibrary.core.data.local.dao.BookDao
import com.mylibrary.core.data.local.dao.BookmarkDao
import com.mylibrary.core.data.local.dao.FlashcardDao
import com.mylibrary.core.data.local.dao.FolderDao
import com.mylibrary.core.data.local.dao.ReaderProfileDao
import com.mylibrary.core.data.local.dao.ReadingPositionDao
import com.mylibrary.core.data.local.dao.ReadingSessionDao
import com.mylibrary.core.data.local.toDomain
import com.mylibrary.core.data.local.toEntity
import com.mylibrary.core.domain.backup.BackupImportResult
import com.mylibrary.core.domain.backup.BackupPayload
import com.mylibrary.core.domain.model.Book
import com.mylibrary.core.domain.repository.BackupRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Full-library backup/restore through SAF (PLAN Phase 1.1).
 *
 * Export writes one ZIP (`manifest.json` + `library.json` — see [BackupCodec]) that the user
 * puts wherever they like. Import is *merge* semantics, never wipe: books are matched by URI,
 * positions/bookmarks/sessions/flashcards are re-pointed at the matched rows, folders by URI,
 * profiles by scope, and settings keys overwrite. A book whose file cannot be opened on this
 * device is reported in [BackupImportResult.missingBooks] and its dependent rows are skipped —
 * importing a position for a book that is not there would only confuse the library.
 */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bookDao: BookDao,
    private val positionDao: ReadingPositionDao,
    private val bookmarkDao: BookmarkDao,
    private val folderDao: FolderDao,
    private val sessionDao: ReadingSessionDao,
    private val flashcardDao: FlashcardDao,
    private val profileDao: ReaderProfileDao,
    private val settingsDataStore: DataStore<Preferences>,
    private val dispatchers: DispatcherProvider,
) : BackupRepository {

    override suspend fun exportBackup(appVersionName: String): ByteArray = withContext(dispatchers.io) {
        val books = bookDao.observeRecentlyAdded("%%", "%%").first().map { it.toDomain() }
        val payload = BackupPayload(
            exportedAtEpochMs = System.currentTimeMillis(),
            appVersionName = appVersionName,
            books = books,
            positions = positionDao.observeAll().first().map { it.toDomain() },
            bookmarks = bookmarkDao.observeAll().first().map { it.toDomain() },
            folders = folderDao.observeAll().first().map { it.toDomain() },
            sessions = sessionDao.observeAll().first().map { it.toDomain() },
            flashcards = books.flatMap { book ->
                flashcardDao.observeForBook(book.id).first()
            }.map { it.toDomain() },
            profiles = profileDao.observeAll().first().map { it.toDomain() },
            settings = settingsDataStore.data.first().asMap().entries.associate { (key, value) ->
                key.name to encodeTypedValue(value)
            },
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(BackupPayload.ENTRY_MANIFEST))
            zip.write(BackupCodec.encodeManifest(payload).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(BackupPayload.ENTRY_PAYLOAD))
            zip.write(BackupCodec.encode(payload).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        out.toByteArray()
    }

    override suspend fun importBackup(bytes: ByteArray): BackupImportResult = withContext(dispatchers.io) {
        val (manifestJson, payloadJson) = readZipEntries(bytes)
        BackupCodec.decodeManifest(manifestJson)
        val payload = BackupCodec.decode(payloadJson)

        // Folders first so books can be re-filed under them.
        val folderRemap = mutableMapOf<Long, Long>()
        for (folder in payload.folders) {
            val existing = folderDao.getByUri(folder.uri)
            folderRemap[folder.id] = existing?.id ?: folderDao.insert(folder.copy(id = 0).toEntity())
        }

        val bookRemap = mutableMapOf<Long, Long>()
        val missing = mutableListOf<String>()
        for (book in payload.books) {
            val existing = bookDao.getByUri(book.uri)
            val remappedFolderId = book.folderId?.let { folderRemap[it] }
            when {
                existing != null -> {
                    bookDao.update(
                        book.copy(id = existing.id, folderId = remappedFolderId).toEntity(),
                    )
                    bookRemap[book.id] = existing.id
                }
                canOpen(book.uri) -> {
                    val newId = bookDao.insert(
                        book.copy(id = Book.NO_ID, folderId = remappedFolderId).toEntity(),
                    )
                    bookRemap[book.id] = newId
                }
                else -> missing += book.title
            }
        }

        var positionsImported = 0
        for (position in payload.positions) {
            val newBookId = bookRemap[position.bookId] ?: continue
            positionDao.upsert(position.copy(bookId = newBookId).toEntity())
            positionsImported++
        }
        var bookmarksImported = 0
        for (bookmark in payload.bookmarks) {
            val newBookId = bookRemap[bookmark.bookId] ?: continue
            bookmarkDao.insert(bookmark.copy(id = 0, bookId = newBookId).toEntity())
            bookmarksImported++
        }
        var sessionsImported = 0
        for (session in payload.sessions) {
            val newBookId = bookRemap[session.bookId] ?: continue
            sessionDao.insert(session.copy(id = 0, bookId = newBookId).toEntity())
            sessionsImported++
        }
        var flashcardsImported = 0
        for (card in payload.flashcards) {
            val newBookId = bookRemap[card.bookId] ?: continue
            flashcardDao.insert(card.copy(id = 0, bookId = newBookId).toEntity())
            flashcardsImported++
        }
        var profilesImported = 0
        for (profile in payload.profiles) {
            val scope = profile.scopeKey
            val remappedScope = if (scope.startsWith(BOOK_SCOPE_PREFIX)) {
                val oldId = scope.removePrefix(BOOK_SCOPE_PREFIX).toLongOrNull()
                val newId = oldId?.let { bookRemap[it] }
                if (newId != null) BOOK_SCOPE_PREFIX + newId else continue
            } else {
                scope
            }
            profileDao.upsert(profile.copy(id = 0, scopeKey = remappedScope).toEntity())
            profilesImported++
        }

        importSettings(payload.settings)

        BackupImportResult(
            booksImported = bookRemap.size,
            positionsImported = positionsImported,
            bookmarksImported = bookmarksImported,
            sessionsImported = sessionsImported,
            flashcardsImported = flashcardsImported,
            profilesImported = profilesImported,
            missingBooks = missing,
        )
    }

    private suspend fun importSettings(settings: Map<String, String>) {
        if (settings.isEmpty()) return
        settingsDataStore.edit { preferences ->
            for ((name, typed) in settings) {
                val prefix = typed.take(2)
                val raw = typed.drop(2)
                when (prefix) {
                    "b:" -> preferences[booleanPreferencesKey(name)] = raw.toBoolean()
                    "i:" -> raw.toIntOrNull()?.let { preferences[intPreferencesKey(name)] = it }
                    "l:" -> raw.toLongOrNull()?.let { preferences[longPreferencesKey(name)] = it }
                    "f:" -> raw.toFloatOrNull()?.let { preferences[floatPreferencesKey(name)] = it }
                    "d:" -> raw.toDoubleOrNull()?.let { preferences[doublePreferencesKey(name)] = it }
                    else -> preferences[stringPreferencesKey(name)] = raw
                }
            }
        }
    }

    /** True when this device can actually open [uri] (grant held and file present). */
    private fun canOpen(uri: String): Boolean = runCatching {
        context.contentResolver.openFileDescriptor(android.net.Uri.parse(uri), "r")?.use { true } ?: false
    }.getOrDefault(false)

    private fun readZipEntries(bytes: ByteArray): Pair<String, String> {
        var manifest: String? = null
        var payload: String? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val content = zip.readBytesCapped(MAX_ENTRY_BYTES)
                when (entry.name) {
                    BackupPayload.ENTRY_MANIFEST -> manifest = content.toString(Charsets.UTF_8)
                    BackupPayload.ENTRY_PAYLOAD -> payload = content.toString(Charsets.UTF_8)
                }
                entry = zip.nextEntry
            }
        }
        require(manifest != null && payload != null) { "Not a MyLibrary backup (entries missing)" }
        return manifest!! to payload!!
    }

    private fun ZipInputStream.readBytesCapped(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            total += read
            require(total <= limit) { "Backup entry too large" }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_ENTRY_BYTES = 64 * 1024 * 1024
        const val BOOK_SCOPE_PREFIX = "book:"
    }

    private fun encodeTypedValue(value: Any): String = when (value) {
        is Boolean -> "b:$value"
        is Int -> "i:$value"
        is Long -> "l:$value"
        is Float -> "f:$value"
        is Double -> "d:$value"
        else -> "s:$value"
    }
}
