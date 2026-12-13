package com.mylibrary.core.data.di

import com.mylibrary.core.data.backup.BackupManager
import com.mylibrary.core.data.repository.BookmarkRepositoryImpl
import com.mylibrary.core.data.repository.DocumentRepositoryImpl
import com.mylibrary.core.data.repository.FolderRepositoryImpl
import com.mylibrary.core.data.repository.LibraryRepositoryImpl
import com.mylibrary.core.data.repository.ReadingProgressRepositoryImpl
import com.mylibrary.core.data.repository.SearchHistoryRepositoryImpl
import com.mylibrary.core.data.repository.FlashcardRepositoryImpl
import com.mylibrary.core.data.repository.InkRepositoryImpl
import com.mylibrary.core.data.repository.OcrRepositoryImpl
import com.mylibrary.core.data.repository.ReaderProfileRepositoryImpl
import com.mylibrary.core.data.repository.ReadingSessionRepositoryImpl
import com.mylibrary.core.data.repository.SearchIndexRepositoryImpl
import com.mylibrary.core.data.repository.SyncOpRepositoryImpl
import com.mylibrary.core.data.repository.WorkRepositoryImpl
import com.mylibrary.core.data.repository.SettingsRepositoryImpl
import com.mylibrary.core.domain.repository.BackupRepository
import com.mylibrary.core.domain.repository.BookmarkRepository
import com.mylibrary.core.domain.repository.DocumentRepository
import com.mylibrary.core.domain.repository.FolderRepository
import com.mylibrary.core.domain.repository.LibraryRepository
import com.mylibrary.core.domain.repository.ReadingProgressRepository
import com.mylibrary.core.domain.repository.SearchHistoryRepository
import com.mylibrary.core.domain.repository.FlashcardRepository
import com.mylibrary.core.domain.repository.InkRepository
import com.mylibrary.core.domain.repository.OcrRepository
import com.mylibrary.core.domain.repository.ReaderProfileRepository
import com.mylibrary.core.domain.repository.ReadingSessionRepository
import com.mylibrary.core.domain.repository.SearchIndexRepository
import com.mylibrary.core.domain.repository.SyncOpRepository
import com.mylibrary.core.domain.repository.WorkRepository
import com.mylibrary.core.domain.repository.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Binds each repository interface to its implementation.
 *
 * This module is what makes the dependency rule enforceable rather than aspirational: feature
 * modules depend on `:core:core-domain`, which declares only the interfaces, so the compiler — not
 * a convention — is what stops a ViewModel from reaching into a DAO.
 */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindLibraryRepository(impl: LibraryRepositoryImpl): LibraryRepository

    @Binds
    @Singleton
    abstract fun bindReadingProgressRepository(
        impl: ReadingProgressRepositoryImpl,
    ): ReadingProgressRepository

    @Binds
    @Singleton
    abstract fun bindBookmarkRepository(impl: BookmarkRepositoryImpl): BookmarkRepository

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(impl: SettingsRepositoryImpl): SettingsRepository

    @Binds
    @Singleton
    abstract fun bindDocumentRepository(impl: DocumentRepositoryImpl): DocumentRepository

    @Binds
    @Singleton
    abstract fun bindFolderRepository(impl: FolderRepositoryImpl): FolderRepository

    @Binds
    @Singleton
    abstract fun bindSearchHistoryRepository(
        impl: SearchHistoryRepositoryImpl,
    ): SearchHistoryRepository

    @Binds
    @Singleton
    abstract fun bindSearchIndexRepository(
        impl: SearchIndexRepositoryImpl,
    ): SearchIndexRepository

    @Binds
    @Singleton
    abstract fun bindReaderProfileRepository(
        impl: ReaderProfileRepositoryImpl,
    ): ReaderProfileRepository

    @Binds
    @Singleton
    abstract fun bindReadingSessionRepository(
        impl: ReadingSessionRepositoryImpl,
    ): ReadingSessionRepository

    @Binds
    @Singleton
    abstract fun bindSyncOpRepository(
        impl: SyncOpRepositoryImpl,
    ): SyncOpRepository

    @Binds
    @Singleton
    abstract fun bindWorkRepository(
        impl: WorkRepositoryImpl,
    ): WorkRepository

    @Binds
    @Singleton
    abstract fun bindOcrRepository(
        impl: OcrRepositoryImpl,
    ): OcrRepository

    @Binds
    @Singleton
    abstract fun bindInkRepository(
        impl: InkRepositoryImpl,
    ): InkRepository

    @Binds
    @Singleton
    abstract fun bindBackupRepository(
        impl: BackupManager,
    ): BackupRepository

    @Binds
    @Singleton
    abstract fun bindFlashcardRepository(
        impl: FlashcardRepositoryImpl,
    ): FlashcardRepository
}
