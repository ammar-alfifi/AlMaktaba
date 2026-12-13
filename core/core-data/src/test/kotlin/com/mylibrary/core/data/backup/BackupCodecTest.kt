package com.mylibrary.core.data.backup

import com.google.common.truth.Truth.assertThat
import com.mylibrary.core.domain.backup.BackupPayload
import com.mylibrary.core.domain.model.Book
import com.mylibrary.core.domain.model.BookFormat
import com.mylibrary.core.domain.model.Bookmark
import com.mylibrary.core.domain.model.Folder
import com.mylibrary.core.domain.model.ReadingLocator
import com.mylibrary.core.domain.model.ReadingPosition
import com.mylibrary.core.domain.model.ReaderProfile
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The backup wire format round-trips losslessly, and unknown/newer versions are rejected
 * rather than half-imported. Robolectric because `org.json` is the real Android implementation
 * there (the stubbed android.jar would return defaults).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupCodecTest {

    private val payload = BackupPayload(
        exportedAtEpochMs = 1_700_000_000_000L,
        appVersionName = "1.0.1",
        books = listOf(
            Book(
                id = 7, title = "كتاب الاختبار", author = "مؤلف",
                uri = "content://books/7", format = BookFormat.EPUB,
                sizeBytes = 1234, contentCount = 12, language = "ar",
                isFavorite = true, addedAt = 100L, lastOpenedAt = 200L, folderId = 3L,
            ),
            Book(
                id = 8, title = "Minimal", author = null,
                uri = "content://books/8", format = BookFormat.PDF,
                addedAt = 300L,
            ),
        ),
        positions = listOf(
            ReadingPosition(
                bookId = 7, locator = ReadingLocator.Reflowable(2, 450),
                percent = 0.42f, updatedAt = 999L, excerpt = "مقتطف",
            ),
        ),
        bookmarks = listOf(
            Bookmark(
                id = 1, bookId = 7, locator = ReadingLocator.Paged(12),
                label = "صفحة ١٣", excerpt = "نص", note = "ملاحظة",
                colorArgb = 0xFFFF0000.toInt(), createdAt = 555L,
            ),
        ),
        folders = listOf(
            Folder(id = 3, uri = "content://tree/3", name = "السلسلة", addedAt = 50L),
        ),
        profiles = listOf(
            ReaderProfile(
                scopeKey = ReaderProfile.bookScope(7), fontScale = 1.3f,
                autoWarmth = true,
            ),
        ),
        settings = mapOf("theme_mode" to "s:DARK", "keep_screen_on" to "b:true"),
    )

    @Test
    fun roundTripPreservesTheWholePayload() {
        val decoded = BackupCodec.decode(BackupCodec.encode(payload))
        assertThat(decoded.formatVersion).isEqualTo(BackupPayload.CURRENT_VERSION)
        assertThat(decoded.exportedAtEpochMs).isEqualTo(payload.exportedAtEpochMs)
        assertThat(decoded.books).isEqualTo(payload.books)
        assertThat(decoded.positions).isEqualTo(payload.positions)
        assertThat(decoded.bookmarks).isEqualTo(payload.bookmarks)
        assertThat(decoded.folders).isEqualTo(payload.folders)
        assertThat(decoded.profiles).isEqualTo(payload.profiles)
        assertThat(decoded.settings).isEqualTo(payload.settings)
    }

    @Test
    fun manifestRoundTripsAndCarriesCounts() {
        val manifest = BackupCodec.decodeManifest(BackupCodec.encodeManifest(payload))
        assertThat(manifest.getInt("formatVersion")).isEqualTo(1)
        assertThat(manifest.getString("appVersionName")).isEqualTo("1.0.1")
        assertThat(manifest.getInt("books")).isEqualTo(2)
    }

    @Test
    fun futureFormatVersionIsRejected() {
        val future = BackupCodec.encode(payload).replace("\"formatVersion\":1", "\"formatVersion\":99")
        val failure = runCatching { BackupCodec.decode(future) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(failure?.message).contains("99")
    }

    @Test
    fun garbageIsRejectedNotHalfImported() {
        assertThat(runCatching { BackupCodec.decode("not json") }.isFailure).isTrue()
    }
}
