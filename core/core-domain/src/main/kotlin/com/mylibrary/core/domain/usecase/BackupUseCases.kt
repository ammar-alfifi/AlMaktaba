package com.mylibrary.core.domain.usecase

import com.mylibrary.core.domain.backup.BackupImportResult
import com.mylibrary.core.domain.repository.BackupRepository
import javax.inject.Inject

/** Writes the complete library backup ZIP. */
class ExportBackupUseCase @Inject constructor(
    private val backupRepository: BackupRepository,
) {
    suspend operator fun invoke(appVersionName: String): ByteArray =
        backupRepository.exportBackup(appVersionName)
}

/** Merges a backup ZIP back into the library. */
class ImportBackupUseCase @Inject constructor(
    private val backupRepository: BackupRepository,
) {
    suspend operator fun invoke(bytes: ByteArray): BackupImportResult =
        backupRepository.importBackup(bytes)
}
