package com.mylibrary.core.domain.backup

import com.mylibrary.core.domain.knowledge.Flashcard
import com.mylibrary.core.domain.model.Bookmark
import com.mylibrary.core.domain.model.Folder
import com.mylibrary.core.domain.model.Book
import com.mylibrary.core.domain.model.ReaderProfile
import com.mylibrary.core.domain.model.ReadingPosition
import com.mylibrary.core.domain.model.ReadingSession

/**
 * The complete, portable state of the library (PLAN Phase 1.1): one versioned payload that a
 * single ZIP+JSON file carries through SAF.
 *
 * Book *bytes* are deliberately not inside: the library reads through SAF grants that cannot be
 * exported. The backup carries everything about the reading life — books (by URI), positions,
 * bookmarks, folders, sessions, flashcards, profiles and the raw settings map — and restoring
 * re-links by URI, so a backup taken on one device restores onto the same files picked again
 * through the system picker on another.
 */
data class BackupPayload(
    val formatVersion: Int = CURRENT_VERSION,
    val exportedAtEpochMs: Long,
    val appVersionName: String,
    val books: List<Book> = emptyList(),
    val positions: List<ReadingPosition> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val folders: List<Folder> = emptyList(),
    val sessions: List<ReadingSession> = emptyList(),
    val flashcards: List<Flashcard> = emptyList(),
    val profiles: List<ReaderProfile> = emptyList(),
    /**
     * Settings as typed entries: `s:`/`b:`/`i:`/`l:`/`f:`/`d:` prefix + raw value, keyed by the
     * DataStore preference name. Typed so a restore never guesses a boolean out of a string.
     */
    val settings: Map<String, String> = emptyMap(),
) {
    companion object {
        const val CURRENT_VERSION = 1

        /** The file name the export picker suggests. */
        const val SUGGESTED_FILE_NAME = "mylibrary-backup.zip"

        /** Entry names inside the backup ZIP. */
        const val ENTRY_MANIFEST = "manifest.json"
        const val ENTRY_PAYLOAD = "library.json"
    }
}

/** What an import actually did, for the user-facing confirmation. */
data class BackupImportResult(
    val booksImported: Int,
    val positionsImported: Int,
    val bookmarksImported: Int,
    val sessionsImported: Int,
    val flashcardsImported: Int,
    val profilesImported: Int,
    /** Books in the backup whose file was not found on this device (skipped, listed by title). */
    val missingBooks: List<String> = emptyList(),
)
