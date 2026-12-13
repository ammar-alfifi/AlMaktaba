package com.mylibrary.core.domain.repository

import com.mylibrary.core.domain.backup.BackupImportResult

/**
 * Full-library backup/restore (PLAN Phase 1.1).
 *
 * Export produces one ZIP (manifest + JSON payload) the user stores wherever they like;
 * import merges it back by URI. Book *bytes* never travel — SAF grants cannot be exported —
 * so a restore re-links to the same files picked again on the new device.
 */
interface BackupRepository {

    /** Serialises the whole library (books/positions/bookmarks/folders/sessions/cards/profiles/settings). */
    suspend fun exportBackup(appVersionName: String): ByteArray

    /**
     * Merges a backup created by [exportBackup] into the current library.
     *
     * @throws IllegalArgumentException when [bytes] is not a supported backup.
     */
    suspend fun importBackup(bytes: ByteArray): BackupImportResult
}
