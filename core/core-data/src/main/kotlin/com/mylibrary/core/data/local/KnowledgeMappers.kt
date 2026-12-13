package com.mylibrary.core.data.local

import com.mylibrary.core.domain.knowledge.Flashcard
import com.mylibrary.core.domain.knowledge.FsrsCardState
import com.mylibrary.core.domain.knowledge.HlcTimestamp
import com.mylibrary.core.domain.knowledge.SyncOp
import com.mylibrary.core.domain.knowledge.SyncOpKind
import com.mylibrary.core.domain.model.Creator
import com.mylibrary.core.domain.model.CreatorRole
import com.mylibrary.core.domain.model.Edition
import com.mylibrary.core.domain.model.EditionFile
import com.mylibrary.core.domain.model.FieldProvenance
import com.mylibrary.core.domain.model.Identifier
import com.mylibrary.core.domain.model.InkPoint
import com.mylibrary.core.domain.model.InkStroke
import com.mylibrary.core.domain.model.OcrWord
import com.mylibrary.core.domain.model.PageTurnEffect
import com.mylibrary.core.domain.model.ReaderProfile
import com.mylibrary.core.domain.model.ReadingDirection
import com.mylibrary.core.domain.model.ReadingSession
import com.mylibrary.core.domain.model.TextAlignment
import com.mylibrary.core.domain.model.UniversalLocator
import com.mylibrary.core.domain.model.Work
import com.mylibrary.core.data.local.entity.BookMetaEntity
import com.mylibrary.core.data.local.entity.EditionEntity
import com.mylibrary.core.data.local.entity.FlashcardEntity
import com.mylibrary.core.data.local.entity.InkStrokeEntity
import com.mylibrary.core.data.local.entity.OcrWordEntity
import com.mylibrary.core.data.local.entity.ReaderProfileEntity
import com.mylibrary.core.data.local.entity.ReadingSessionEntity
import com.mylibrary.core.data.local.entity.SyncOpEntity
import com.mylibrary.core.data.local.entity.WorkEntity

/**
 * Mapping for the v4 knowledge tables — same boundary rule as `Mappers.kt`: entities never grow
 * behaviour, domain types never learn columns, and undecodable stored strings degrade to nulls
 * or defaults instead of throwing at launch.
 */

// ---------- Reader profiles ----------

internal fun ReaderProfileEntity.toDomain(): ReaderProfile = ReaderProfile(
    id = id,
    scopeKey = scopeKey,
    fontScale = fontScale,
    lineHeightScale = lineHeightScale,
    marginScale = marginScale,
    paragraphSpacingScale = paragraphSpacingScale,
    firstLineIndent = firstLineIndent,
    textAlign = textAlign.toEnumOrNull(),
    pageTurnEffect = pageTurnEffect.toEnumOrNull(),
    readingDirection = readingDirection.toEnumOrNull(),
    tapToTurnPages = tapToTurnPages,
    autoWarmth = autoWarmth,
    gestureBindings = decodeGestureBindings(gestureBindings),
)

internal fun ReaderProfile.toEntity(): ReaderProfileEntity = ReaderProfileEntity(
    id = id,
    scopeKey = scopeKey,
    fontScale = fontScale,
    lineHeightScale = lineHeightScale,
    marginScale = marginScale,
    paragraphSpacingScale = paragraphSpacingScale,
    firstLineIndent = firstLineIndent,
    textAlign = textAlign?.name,
    pageTurnEffect = pageTurnEffect?.name,
    readingDirection = readingDirection?.name,
    tapToTurnPages = tapToTurnPages,
    autoWarmth = autoWarmth,
    gestureBindings = encodeGestureBindings(gestureBindings),
)

/** Field-wise merge: [overlay]'s set fields win over [base]'s. Both may be the same scope. */
internal fun mergeProfiles(base: ReaderProfile?, overlay: ReaderProfile?): ReaderProfile? {
    if (base == null) return overlay
    if (overlay == null) return base
    return ReaderProfile(
        id = overlay.id.takeIf { it != ReaderProfile.NO_ID } ?: base.id,
        scopeKey = overlay.scopeKey,
        fontScale = overlay.fontScale ?: base.fontScale,
        lineHeightScale = overlay.lineHeightScale ?: base.lineHeightScale,
        marginScale = overlay.marginScale ?: base.marginScale,
        paragraphSpacingScale = overlay.paragraphSpacingScale ?: base.paragraphSpacingScale,
        firstLineIndent = overlay.firstLineIndent ?: base.firstLineIndent,
        textAlign = overlay.textAlign ?: base.textAlign,
        pageTurnEffect = overlay.pageTurnEffect ?: base.pageTurnEffect,
        readingDirection = overlay.readingDirection ?: base.readingDirection,
        tapToTurnPages = overlay.tapToTurnPages ?: base.tapToTurnPages,
        autoWarmth = overlay.autoWarmth ?: base.autoWarmth,
        gestureBindings = overlay.gestureBindings.ifEmpty { base.gestureBindings },
    )
}

private fun encodeGestureBindings(bindings: Map<String, String>): String =
    bindings.entries.joinToString(";") { (gesture, action) -> "$gesture=$action" }

private fun decodeGestureBindings(encoded: String): Map<String, String> =
    encoded.split(';').mapNotNull { part ->
        val eq = part.indexOf('=')
        if (eq <= 0) null else part.substring(0, eq) to part.substring(eq + 1)
    }.toMap()

private inline fun <reified T : Enum<T>> String?.toEnumOrNull(): T? =
    this?.let { name -> enumValues<T>().firstOrNull { it.name == name } }

// ---------- Sessions ----------

internal fun ReadingSessionEntity.toDomain(): ReadingSession = ReadingSession(
    id = id,
    bookId = bookId,
    startedAtEpochMs = startedAt,
    endedAtEpochMs = endedAt,
    unitsRead = unitsRead,
    fractionRead = fractionRead,
)

internal fun ReadingSession.toEntity(): ReadingSessionEntity = ReadingSessionEntity(
    id = id,
    bookId = bookId,
    startedAt = startedAtEpochMs,
    endedAt = endedAtEpochMs,
    unitsRead = unitsRead,
    fractionRead = fractionRead,
)

// ---------- Sync ops ----------

internal fun SyncOpEntity.toDomain(): SyncOp? {
    val hlc = HlcTimestamp.parse(hlc) ?: return null
    val kind = SyncOpKind.entries.firstOrNull { it.name == this.kind } ?: return null
    return SyncOp(
        opId = opId,
        hlc = hlc,
        kind = kind,
        targetKey = targetKey,
        payload = payload,
        tombstone = tombstone,
        createdAtEpochMs = createdAt,
    )
}

internal fun SyncOp.toEntity(): SyncOpEntity = SyncOpEntity(
    opId = opId,
    hlc = hlc.toString(),
    kind = kind.name,
    targetKey = targetKey,
    payload = payload,
    tombstone = tombstone,
    createdAt = createdAtEpochMs,
)

// ---------- Works / editions / book meta ----------

private const val FIELD_SEP = "\u001F"
private const val RECORD_SEP = "\u001E"

internal fun WorkEntity.toDomain(): Work = Work(
    id = id,
    title = title,
    titleProvenance = FieldProvenance(titleSource, titleConfidence.coerceIn(0f, 1f)),
    creators = creators.split(RECORD_SEP).mapNotNull { record ->
        val parts = record.split(FIELD_SEP)
        if (parts.size < 2 || parts[0].isBlank()) null
        else Creator(
            name = parts[0],
            role = enumValues<CreatorRole>().firstOrNull { it.name == parts[1] } ?: CreatorRole.OTHER,
        )
    },
    series = series,
    seriesIndex = seriesIndex,
    language = language,
    subjects = subjects.split('\n').filter { it.isNotBlank() },
    identifiers = identifiers.split('\n').mapNotNull { line ->
        val colon = line.indexOf(':')
        if (colon <= 0) null else Identifier(line.substring(0, colon), line.substring(colon + 1))
    },
)

internal fun Work.toEntity(): WorkEntity = WorkEntity(
    id = id,
    title = title,
    titleSource = titleProvenance.source,
    titleConfidence = titleProvenance.confidence,
    creators = creators.joinToString(RECORD_SEP) { "${it.name}$FIELD_SEP${it.role.name}" },
    series = series,
    seriesIndex = seriesIndex,
    language = language,
    subjects = subjects.joinToString("\n"),
    identifiers = identifiers.joinToString("\n") { "${it.scheme}:${it.value}" },
)

internal fun EditionEntity.toDomain(): Edition = Edition(
    id = id,
    workId = workId,
    publisher = publisher,
    year = year,
    contentCount = contentCount,
    editionLanguage = editionLanguage,
    provenance = FieldProvenance(source, confidence.coerceIn(0f, 1f)),
)

internal fun Edition.toEntity(): EditionEntity = EditionEntity(
    id = id,
    workId = workId,
    publisher = publisher,
    year = year,
    contentCount = contentCount,
    editionLanguage = editionLanguage,
    source = provenance.source,
    confidence = provenance.confidence,
)

internal fun BookMetaEntity.toDomain(): EditionFile = EditionFile(
    bookId = bookId,
    sha256 = sha256,
    sampleFingerprint = sampleFingerprint,
    charsetOverride = charsetOverride,
    workId = workId,
    editionId = editionId,
)

internal fun EditionFile.toEntity(): BookMetaEntity = BookMetaEntity(
    bookId = bookId,
    sha256 = sha256,
    sampleFingerprint = sampleFingerprint,
    charsetOverride = charsetOverride,
    workId = workId,
    editionId = editionId,
)

// ---------- OCR / ink ----------

internal fun OcrWordEntity.toDomain(): OcrWord = OcrWord(
    id = id,
    bookId = bookId,
    pageIndex = pageIndex,
    text = text,
    left = left,
    top = top,
    right = right,
    bottom = bottom,
    confidence = confidence,
)

internal fun OcrWord.toEntity(): OcrWordEntity = OcrWordEntity(
    id = id,
    bookId = bookId,
    pageIndex = pageIndex,
    text = text,
    left = left,
    top = top,
    right = right,
    bottom = bottom,
    confidence = confidence,
)

internal fun InkStrokeEntity.toDomain(): InkStroke = InkStroke(
    id = id,
    bookId = bookId,
    pageIndex = pageIndex,
    points = points.split(';').mapNotNull { pair ->
        val xy = pair.split(',')
        val x = xy.getOrNull(0)?.toFloatOrNull()
        val y = xy.getOrNull(1)?.toFloatOrNull()
        if (x == null || y == null) null else InkPoint(x, y)
    },
    colorArgb = colorArgb,
    widthNormalized = widthNormalized,
    createdAtEpochMs = createdAt,
)

internal fun InkStroke.toEntity(): InkStrokeEntity = InkStrokeEntity(
    id = id,
    bookId = bookId,
    pageIndex = pageIndex,
    points = points.joinToString(";") { "${it.x},${it.y}" },
    colorArgb = colorArgb,
    widthNormalized = widthNormalized,
    createdAt = createdAtEpochMs,
)

// ---------- Flashcards ----------

internal fun FlashcardEntity.toDomain(): Flashcard {
    // A locator that no longer parses degrades to a percent locator at the card's book, so the
    // card still opens *somewhere* sensible rather than crashing a due-cards list.
    val locator = UniversalLocator.parse(locator)
        ?: UniversalLocator.percentOnly(workId = bookId, percent = 0f)
    return Flashcard(
        id = id,
        bookId = bookId,
        locator = locator,
        front = front,
        back = back,
        state = FsrsCardState(
            stabilityDays = stability,
            difficulty = difficulty,
            elapsedDays = elapsedDays,
            scheduledDays = scheduledDays,
            reps = reps,
            lapses = lapses,
            lastReviewedAtEpochMs = lastReviewedAt,
        ),
        createdAtEpochMs = createdAt,
    )
}

internal fun Flashcard.toEntity(): FlashcardEntity = FlashcardEntity(
    id = id,
    bookId = bookId,
    locator = locator.encoded(),
    front = front,
    back = back,
    stability = state.stabilityDays,
    difficulty = state.difficulty,
    elapsedDays = state.elapsedDays,
    scheduledDays = state.scheduledDays,
    reps = state.reps,
    lapses = state.lapses,
    lastReviewedAt = state.lastReviewedAtEpochMs,
    createdAt = createdAtEpochMs,
)
