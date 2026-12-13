package com.mylibrary.core.domain.model

/**
 * One sitting with one book: opened at [startedAt], left at [endedAt] (`null` while open).
 *
 * Sessions are the raw material of the local reading statistics (PLAN Phase 1.9): time and
 * pages/units per book and per day, computed on-device. Nothing here ever leaves the device
 * except through the user's own backup/sync.
 */
data class ReadingSession(
    val id: Long = NO_ID,
    val bookId: Long,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long? = null,
    /** Pages (paged formats) or chapters (reflowable) advanced during the sitting. */
    val unitsRead: Int = 0,
    /** Whole-work fraction covered, 0..1. */
    val fractionRead: Float = 0f,
) {
    /** Elapsed sitting time; an open session reports 0 until it is ended. */
    val durationMs: Long get() = (endedAtEpochMs ?: startedAtEpochMs) - startedAtEpochMs

    fun endedAt(epochMs: Long, unitsRead: Int, fractionRead: Float): ReadingSession = copy(
        endedAtEpochMs = epochMs,
        unitsRead = unitsRead.coerceAtLeast(0),
        fractionRead = fractionRead.coerceIn(0f, 1f),
    )

    companion object {
        const val NO_ID: Long = 0L
    }
}

/** Aggregated reading for one calendar day (epoch day = ms / 86_400_000, UTC). */
data class DailyReadingStats(
    val epochDay: Long,
    val totalMs: Long,
    val sessions: Int,
    val unitsRead: Int,
) {
    companion object {
        const val DAY_MS = 86_400_000L

        fun epochDayOf(epochMs: Long): Long = Math.floorDiv(epochMs, DAY_MS)

        /** Sums [sessions] per start day; open sessions contribute their elapsed-so-far. */
        fun summarize(sessions: List<ReadingSession>, nowEpochMs: Long): List<DailyReadingStats> =
            sessions.groupBy { epochDayOf(it.startedAtEpochMs) }
                .map { (day, daySessions) ->
                    DailyReadingStats(
                        epochDay = day,
                        totalMs = daySessions.sumOf { (it.endedAtEpochMs ?: nowEpochMs) - it.startedAtEpochMs }
                            .coerceAtLeast(0),
                        sessions = daySessions.size,
                        unitsRead = daySessions.sumOf { it.unitsRead },
                    )
                }
                .sortedBy { it.epochDay }
    }
}
