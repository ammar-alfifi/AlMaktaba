package com.mylibrary.core.data.backup

import com.mylibrary.core.domain.backup.BackupPayload
import com.mylibrary.core.domain.knowledge.Flashcard
import com.mylibrary.core.domain.knowledge.FsrsCardState
import com.mylibrary.core.domain.model.Book
import com.mylibrary.core.domain.model.BookFormat
import com.mylibrary.core.domain.model.Bookmark
import com.mylibrary.core.domain.model.Folder
import com.mylibrary.core.domain.model.PageTurnEffect
import com.mylibrary.core.domain.model.ReaderProfile
import com.mylibrary.core.domain.model.ReadingDirection
import com.mylibrary.core.domain.model.ReadingLocator
import com.mylibrary.core.domain.model.ReadingPosition
import com.mylibrary.core.domain.model.ReadingSession
import com.mylibrary.core.domain.model.TextAlignment
import com.mylibrary.core.domain.model.UniversalLocator
import org.json.JSONArray
import org.json.JSONObject

/**
 * The versioned backup wire format (PLAN Phase 1.1): `library.json` inside a ZIP, plus a
 * `manifest.json` envelope naming the format version, app version and export time.
 *
 * JSON is written with `org.json` (present on Android and under Robolectric) and read back
 * tolerantly: unknown fields are ignored, missing arrays decode as empty, and a payload from a
 * newer format version is rejected loudly rather than half-imported.
 */
object BackupCodec {

    fun encodeManifest(payload: BackupPayload): String = JSONObject()
        .put("format", "mylibrary-backup")
        .put("formatVersion", payload.formatVersion)
        .put("appVersionName", payload.appVersionName)
        .put("exportedAtEpochMs", payload.exportedAtEpochMs)
        .put("books", payload.books.size)
        .toString()

    fun decodeManifest(json: String): JSONObject {
        val manifest = JSONObject(json)
        val version = manifest.optInt("formatVersion", -1)
        require(version in 1..BackupPayload.CURRENT_VERSION) {
            "Unsupported backup format version: $version"
        }
        return manifest
    }

    fun encode(payload: BackupPayload): String = JSONObject()
        .put("formatVersion", payload.formatVersion)
        .put("exportedAtEpochMs", payload.exportedAtEpochMs)
        .put("appVersionName", payload.appVersionName)
        .put("books", JSONArray().apply { payload.books.forEach { put(it.toJson()) } })
        .put("positions", JSONArray().apply { payload.positions.forEach { put(it.toJson()) } })
        .put("bookmarks", JSONArray().apply { payload.bookmarks.forEach { put(it.toJson()) } })
        .put("folders", JSONArray().apply { payload.folders.forEach { put(it.toJson()) } })
        .put("sessions", JSONArray().apply { payload.sessions.forEach { put(it.toJson()) } })
        .put("flashcards", JSONArray().apply { payload.flashcards.forEach { put(it.toJson()) } })
        .put("profiles", JSONArray().apply { payload.profiles.forEach { put(it.toJson()) } })
        .put("settings", JSONObject(payload.settings))
        .toString()

    fun decode(json: String): BackupPayload {
        val root = JSONObject(json)
        val version = root.optInt("formatVersion", -1)
        require(version in 1..BackupPayload.CURRENT_VERSION) {
            "Unsupported backup format version: $version"
        }
        val settings = mutableMapOf<String, String>()
        root.optJSONObject("settings")?.let { obj ->
            for (key in obj.keys()) settings[key] = obj.optString(key)
        }
        return BackupPayload(
            formatVersion = version,
            exportedAtEpochMs = root.optLong("exportedAtEpochMs", 0L),
            appVersionName = root.optString("appVersionName"),
            books = root.optJSONArray("books").objects { it.toBook() },
            positions = root.optJSONArray("positions").objects { it.toPosition() },
            bookmarks = root.optJSONArray("bookmarks").objects { it.toBookmark() },
            folders = root.optJSONArray("folders").objects { it.toFolder() },
            sessions = root.optJSONArray("sessions").objects { it.toSession() },
            flashcards = root.optJSONArray("flashcards").objects { it.toFlashcard() },
            profiles = root.optJSONArray("profiles").objects { it.toProfile() },
            settings = settings,
        )
    }

    // ---------- encoders ----------

    private fun Book.toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("author", author ?: JSONObject.NULL)
        .put("uri", uri).put("format", format.name).put("sizeBytes", sizeBytes)
        .put("coverPath", coverPath ?: JSONObject.NULL)
        .put("contentCount", contentCount ?: JSONObject.NULL)
        .put("language", language ?: JSONObject.NULL)
        .put("isFavorite", isFavorite).put("addedAt", addedAt)
        .put("lastOpenedAt", lastOpenedAt ?: JSONObject.NULL)
        .put("folderId", folderId ?: JSONObject.NULL)

    private fun ReadingPosition.toJson(): JSONObject = JSONObject()
        .put("bookId", bookId).put("locator", locator.encoded())
        .put("percent", percent.toDouble()).put("updatedAt", updatedAt)
        .put("excerpt", excerpt ?: JSONObject.NULL)

    private fun Bookmark.toJson(): JSONObject = JSONObject()
        .put("id", id).put("bookId", bookId).put("locator", locator.encoded())
        .put("label", label ?: JSONObject.NULL).put("excerpt", excerpt ?: JSONObject.NULL)
        .put("note", note ?: JSONObject.NULL)
        .put("colorArgb", colorArgb ?: JSONObject.NULL).put("createdAt", createdAt)

    private fun Folder.toJson(): JSONObject = JSONObject()
        .put("id", id).put("uri", uri).put("name", name)
        .put("addedAt", addedAt).put("lastScannedAt", lastScannedAt ?: JSONObject.NULL)

    private fun ReadingSession.toJson(): JSONObject = JSONObject()
        .put("id", id).put("bookId", bookId).put("startedAt", startedAtEpochMs)
        .put("endedAt", endedAtEpochMs ?: JSONObject.NULL)
        .put("unitsRead", unitsRead).put("fractionRead", fractionRead.toDouble())

    private fun Flashcard.toJson(): JSONObject = JSONObject()
        .put("id", id).put("bookId", bookId).put("locator", locator.encoded())
        .put("front", front).put("back", back)
        .put("stability", state.stabilityDays.toDouble())
        .put("difficulty", state.difficulty.toDouble())
        .put("elapsedDays", state.elapsedDays.toDouble())
        .put("scheduledDays", state.scheduledDays.toDouble())
        .put("reps", state.reps).put("lapses", state.lapses)
        .put("lastReviewedAt", state.lastReviewedAtEpochMs ?: JSONObject.NULL)
        .put("createdAt", createdAtEpochMs)

    private fun ReaderProfile.toJson(): JSONObject = JSONObject()
        .put("id", id).put("scopeKey", scopeKey)
        .put("fontScale", fontScale ?: JSONObject.NULL)
        .put("lineHeightScale", lineHeightScale ?: JSONObject.NULL)
        .put("marginScale", marginScale ?: JSONObject.NULL)
        .put("paragraphSpacingScale", paragraphSpacingScale ?: JSONObject.NULL)
        .put("firstLineIndent", firstLineIndent ?: JSONObject.NULL)
        .put("textAlign", textAlign?.name ?: JSONObject.NULL)
        .put("pageTurnEffect", pageTurnEffect?.name ?: JSONObject.NULL)
        .put("readingDirection", readingDirection?.name ?: JSONObject.NULL)
        .put("tapToTurnPages", tapToTurnPages ?: JSONObject.NULL)
        .put("autoWarmth", autoWarmth ?: JSONObject.NULL)
        .put("gestureBindings", JSONObject(gestureBindings))

    // ---------- decoders ----------

    private fun JSONObject.toBook(): Book = Book(
        id = optLong("id", Book.NO_ID),
        title = optString("title"),
        author = optStringOrNull("author"),
        uri = optString("uri"),
        format = BookFormat.entries.firstOrNull { it.name == optString("format") } ?: BookFormat.TXT,
        sizeBytes = optLong("sizeBytes", 0L),
        coverPath = optStringOrNull("coverPath"),
        contentCount = if (has("contentCount") && !isNull("contentCount")) optInt("contentCount") else null,
        language = optStringOrNull("language"),
        isFavorite = optBoolean("isFavorite", false),
        addedAt = optLong("addedAt", 0L),
        lastOpenedAt = if (has("lastOpenedAt") && !isNull("lastOpenedAt")) optLong("lastOpenedAt") else null,
        folderId = if (has("folderId") && !isNull("folderId")) optLong("folderId") else null,
    )

    private fun JSONObject.toPosition(): ReadingPosition = ReadingPosition(
        bookId = optLong("bookId"),
        locator = ReadingLocator.parse(optString("locator")) ?: ReadingLocator.start,
        percent = optDouble("percent", 0.0).toFloat(),
        updatedAt = optLong("updatedAt", 0L),
        excerpt = optStringOrNull("excerpt"),
    )

    private fun JSONObject.toBookmark(): Bookmark = Bookmark(
        id = optLong("id", Bookmark.NO_ID),
        bookId = optLong("bookId"),
        locator = ReadingLocator.parse(optString("locator")) ?: ReadingLocator.start,
        label = optStringOrNull("label"),
        excerpt = optStringOrNull("excerpt"),
        note = optStringOrNull("note"),
        colorArgb = if (has("colorArgb") && !isNull("colorArgb")) optInt("colorArgb") else null,
        createdAt = optLong("createdAt", 0L),
    )

    private fun JSONObject.toFolder(): Folder = Folder(
        id = optLong("id", Folder.NO_ID),
        uri = optString("uri"),
        name = optString("name"),
        addedAt = optLong("addedAt", 0L),
        lastScannedAt = if (has("lastScannedAt") && !isNull("lastScannedAt")) optLong("lastScannedAt") else null,
    )

    private fun JSONObject.toSession(): ReadingSession = ReadingSession(
        id = optLong("id", ReadingSession.NO_ID),
        bookId = optLong("bookId"),
        startedAtEpochMs = optLong("startedAt", 0L),
        endedAtEpochMs = if (has("endedAt") && !isNull("endedAt")) optLong("endedAt") else null,
        unitsRead = optInt("unitsRead", 0),
        fractionRead = optDouble("fractionRead", 0.0).toFloat(),
    )

    private fun JSONObject.toFlashcard(): Flashcard = Flashcard(
        id = optLong("id", Flashcard.NO_ID),
        bookId = optLong("bookId"),
        locator = UniversalLocator.parse(optString("locator"))
            ?: UniversalLocator.percentOnly(optLong("bookId"), 0f),
        front = optString("front"),
        back = optString("back"),
        state = FsrsCardState(
            stabilityDays = optDouble("stability", 0.0).toFloat(),
            difficulty = optDouble("difficulty", 0.0).toFloat(),
            elapsedDays = optDouble("elapsedDays", 0.0).toFloat(),
            scheduledDays = optDouble("scheduledDays", 0.0).toFloat(),
            reps = optInt("reps", 0),
            lapses = optInt("lapses", 0),
            lastReviewedAtEpochMs = if (has("lastReviewedAt") && !isNull("lastReviewedAt")) {
                optLong("lastReviewedAt")
            } else {
                null
            },
        ),
        createdAtEpochMs = optLong("createdAt", 0L),
    )

    private fun JSONObject.toProfile(): ReaderProfile = ReaderProfile(
        id = optLong("id", ReaderProfile.NO_ID),
        scopeKey = optString("scopeKey"),
        fontScale = optNullableFloat("fontScale"),
        lineHeightScale = optNullableFloat("lineHeightScale"),
        marginScale = optNullableFloat("marginScale"),
        paragraphSpacingScale = optNullableFloat("paragraphSpacingScale"),
        firstLineIndent = optNullableBoolean("firstLineIndent"),
        textAlign = optEnum<TextAlignment>("textAlign"),
        pageTurnEffect = optEnum<PageTurnEffect>("pageTurnEffect"),
        readingDirection = optEnum<ReadingDirection>("readingDirection"),
        tapToTurnPages = optNullableBoolean("tapToTurnPages"),
        autoWarmth = optNullableBoolean("autoWarmth"),
        gestureBindings = optJSONObject("gestureBindings")?.let { obj ->
            obj.keys().asSequence().associateWith { obj.optString(it) }
        } ?: emptyMap(),
    )

    private fun JSONObject.optNullableFloat(key: String): Float? =
        if (has(key) && !isNull(key)) optDouble(key).toFloat() else null

    private fun JSONObject.optNullableBoolean(key: String): Boolean? =
        if (has(key) && !isNull(key)) optBoolean(key) else null

    private inline fun <reified T : Enum<T>> JSONObject.optEnum(key: String): T? {
        val name = optStringOrNull(key) ?: return null
        return enumValues<T>().firstOrNull { it.name == name }
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (has(key) && !isNull(key)) optString(key).ifEmpty { null } else null

    private fun <T> JSONArray?.objects(transform: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index ->
            runCatching { transform(optJSONObject(index) ?: JSONObject()) }.getOrNull()
        }
    }
}
