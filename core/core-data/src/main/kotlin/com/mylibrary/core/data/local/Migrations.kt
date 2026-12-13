package com.mylibrary.core.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Version 1 → 2: device folders.
 *
 * Adds the `folders` table and a nullable `books.folderId`, in the exact shape Room's own generator
 * would produce — the statements below are copied from what it writes for a nullable column without
 * a default, because Room validates the schema after migrating, in production as well as in tests. A
 * `DEFAULT NULL` written here, for instance, would store the *text* `NULL` as the column's default
 * and fail that comparison.
 *
 * **Why `books.folderId` has no foreign key, when the schema obviously wants one.** SQLite cannot add
 * a constraint with `ALTER TABLE`: a foreign key means rebuilding the table — create, copy, drop,
 * rename — and `books` is the *parent* of `reading_positions` and `bookmarks`, both `ON DELETE
 * CASCADE`. Dropping it performs an implicit `DELETE FROM books`, and with foreign keys enabled that
 * cascades: every reading position and every bookmark in the user's library would be deleted by an
 * upgrade. Turning foreign keys off for the duration does not help either, because the pragma is a
 * no-op inside a transaction and Room runs migrations inside one.
 *
 * So the association is enforced where it can be: `FolderRepositoryImpl.deleteFolder` clears the
 * books' folder and deletes the row in a single transaction, which is the same place the "match on
 * URI and update rather than replace" rule already lives.
 */
internal val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `folders` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`uri` TEXT NOT NULL, " +
                "`name` TEXT NOT NULL, " +
                "`addedAt` INTEGER NOT NULL, " +
                "`lastScannedAt` INTEGER)",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_folders_uri` ON `folders` (`uri`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_folders_addedAt` ON `folders` (`addedAt`)")

        db.execSQL("ALTER TABLE `books` ADD COLUMN `folderId` INTEGER")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_books_folderId` ON `books` (`folderId`)")
    }
}

/**
 * Version 2 → 3: the full-text index behind "search inside books".
 *
 * Two child tables, and deliberately no change to `books`. A foreign key on a *child* is safe: the
 * cascade runs when a book is deleted, which is exactly what should happen to its index, and unlike
 * the folder association there is no parent table to rebuild — so the hazard the 1 → 2 migration
 * documents does not arise here.
 *
 * The statements are written in the shape Room's generator produces, because Room validates the
 * schema after migrating in production as well as in tests.
 */
internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `search_index` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`bookId` INTEGER NOT NULL, " +
                "`label` TEXT, " +
                "`locator` TEXT NOT NULL, " +
                "`text` TEXT NOT NULL, " +
                "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_search_index_bookId` " +
                "ON `search_index` (`bookId`)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `indexed_books` (" +
                "`bookId` INTEGER NOT NULL, " +
                "`indexedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`bookId`), " +
                "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
    }
}

/**
 * Version 3 → 4: the knowledge layer (PLAN Phase 1).
 *
 * Two kinds of change, both append-only so existing rows survive untouched:
 *
 *  1. **Normalised search columns** (`books.titleNormalized`/`authorNormalized`,
 *     `search_index.textNormalized`), added `NOT NULL DEFAULT ''`. Existing rows carry the empty
 *     string — they keep matching exact searches, and gain stemmed matching the next time they
 *     are saved/re-indexed. A backfill would need the Kotlin normaliser inside SQL, which cannot
 *     happen; the empty default is the honest state, not a migration shortcut.
 *  2. **New child/loose tables**: reader profiles, reading sessions, the sync op log, works,
 *     editions, per-file metadata, OCR words, ink strokes and flashcards. Child tables cascade
 *     from `books`; `works`/`editions` are loose (no FK), exactly like the folder association in
 *     1 → 2, for the same rebuild-avoidance reason.
 *
 * Statements are written in the shape Room's generator produces, because Room validates the
 * schema after migrating.
 */
internal val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `books` ADD COLUMN `titleNormalized` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `books` ADD COLUMN `authorNormalized` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `search_index` ADD COLUMN `textNormalized` TEXT NOT NULL DEFAULT ''")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `reader_profiles` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`scopeKey` TEXT NOT NULL, " +
                "`fontScale` REAL, " +
                "`lineHeightScale` REAL, " +
                "`marginScale` REAL, " +
                "`paragraphSpacingScale` REAL, " +
                "`firstLineIndent` INTEGER, " +
                "`textAlign` TEXT, " +
                "`pageTurnEffect` TEXT, " +
                "`readingDirection` TEXT, " +
                "`tapToTurnPages` INTEGER, " +
                "`autoWarmth` INTEGER, " +
                "`gestureBindings` TEXT NOT NULL)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_reader_profiles_scopeKey` " +
                "ON `reader_profiles` (`scopeKey`)",
        )

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `reading_sessions` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`bookId` INTEGER NOT NULL, " +
                "`startedAt` INTEGER NOT NULL, " +
                "`endedAt` INTEGER, " +
                "`unitsRead` INTEGER NOT NULL, " +
                "`fractionRead` REAL NOT NULL, " +
                "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_sessions_bookId` ON `reading_sessions` (`bookId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_sessions_startedAt` ON `reading_sessions` (`startedAt`)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sync_ops` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`opId` TEXT NOT NULL, " +
                "`hlc` TEXT NOT NULL, " +
                "`kind` TEXT NOT NULL, " +
                "`targetKey` TEXT NOT NULL, " +
                "`payload` TEXT NOT NULL, " +
                "`tombstone` INTEGER NOT NULL, " +
                "`createdAt` INTEGER NOT NULL)",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_ops_opId` ON `sync_ops` (`opId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_ops_targetKey` ON `sync_ops` (`targetKey`)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `works` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`title` TEXT NOT NULL, " +
                "`titleSource` TEXT NOT NULL, " +
                "`titleConfidence` REAL NOT NULL, " +
                "`creators` TEXT NOT NULL, " +
                "`series` TEXT, " +
                "`seriesIndex` REAL, " +
                "`language` TEXT, " +
                "`subjects` TEXT NOT NULL, " +
                "`identifiers` TEXT NOT NULL)",
        )

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `editions` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`workId` INTEGER, " +
                "`publisher` TEXT, " +
                "`year` INTEGER, " +
                "`contentCount` INTEGER, " +
                "`editionLanguage` TEXT, " +
                "`source` TEXT NOT NULL, " +
                "`confidence` REAL NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_editions_workId` ON `editions` (`workId`)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `book_meta` (" +
                "`bookId` INTEGER NOT NULL, " +
                "`sha256` TEXT, " +
                "`sampleFingerprint` TEXT, " +
                "`charsetOverride` TEXT, " +
                "`workId` INTEGER, " +
                "`editionId` INTEGER, " +
                "PRIMARY KEY(`bookId`), " +
                "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_book_meta_workId` ON `book_meta` (`workId`)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `ocr_words` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`bookId` INTEGER NOT NULL, " +
                "`pageIndex` INTEGER NOT NULL, " +
                "`text` TEXT NOT NULL, " +
                "`left` REAL NOT NULL, " +
                "`top` REAL NOT NULL, " +
                "`right` REAL NOT NULL, " +
                "`bottom` REAL NOT NULL, " +
                "`confidence` REAL NOT NULL, " +
                "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ocr_words_bookId_pageIndex` " +
                "ON `ocr_words` (`bookId`, `pageIndex`)",
        )

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `ink_strokes` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`bookId` INTEGER NOT NULL, " +
                "`pageIndex` INTEGER NOT NULL, " +
                "`points` TEXT NOT NULL, " +
                "`colorArgb` INTEGER NOT NULL, " +
                "`widthNormalized` REAL NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ink_strokes_bookId` ON `ink_strokes` (`bookId`)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `flashcards` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`bookId` INTEGER NOT NULL, " +
                "`locator` TEXT NOT NULL, " +
                "`front` TEXT NOT NULL, " +
                "`back` TEXT NOT NULL, " +
                "`stability` REAL NOT NULL, " +
                "`difficulty` REAL NOT NULL, " +
                "`elapsedDays` REAL NOT NULL, " +
                "`scheduledDays` REAL NOT NULL, " +
                "`reps` INTEGER NOT NULL, " +
                "`lapses` INTEGER NOT NULL, " +
                "`lastReviewedAt` INTEGER, " +
                "`createdAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_flashcards_bookId` ON `flashcards` (`bookId`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_flashcards_lastReviewedAt` " +
                "ON `flashcards` (`lastReviewedAt`)",
        )
    }
}

/** Every migration the database needs, in order. Registered by `DataModule`. */
internal val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
