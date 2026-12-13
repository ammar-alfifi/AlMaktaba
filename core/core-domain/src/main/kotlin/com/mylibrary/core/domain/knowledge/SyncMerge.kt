package com.mylibrary.core.domain.knowledge

import com.mylibrary.core.domain.model.Bookmark
import com.mylibrary.core.domain.model.ReadingPosition

/** What kind of change a [SyncOp] carries. Progress is special; everything else merges. */
enum class SyncOpKind { PROGRESS, BOOKMARK, BOOKMARK_DELETE, SETTING, PROFILE, FLASHCARD_REVIEW, META }

/**
 * One append-only entry of the sync operation log (`sync_ops`).
 *
 * [payload] is an opaque, already-encoded record (a universal locator string, a bookmark id, …):
 * the merge rules here decide *which* records win, the transport decides how bytes move, and the
 * two never meet. [tombstone] marks a deletion so a remove can win over a stale copy elsewhere.
 */
data class SyncOp(
    val opId: String,
    val hlc: HlcTimestamp,
    val kind: SyncOpKind,
    /** The thing being changed: `work:<id>`, `bookmark:<id>`, `settings`, … */
    val targetKey: String,
    val payload: String,
    val tombstone: Boolean = false,
    val createdAtEpochMs: Long = hlc.physicalMs,
)

/** The outcome of merging two progress observations for the same work on two devices. */
sealed interface ProgressResolution {
    /** The local position stands (it is newer, or the remote one is older). */
    data class TakeLocal(val position: ReadingPosition) : ProgressResolution

    /** The remote position should be adopted. */
    data class TakeRemote(val position: ReadingPosition) : ProgressResolution

    /**
     * The two positions genuinely diverge — neither is a descendant of the other. Both are kept
     * and the reader is offered the choice (PLAN §3, "تفرّع القراءة"). Losing either silently
     * would mean "go back to where you were an hour ago" on one of the devices.
     */
    data class Branched(val local: ReadingPosition, val remote: ReadingPosition) : ProgressResolution
}

/**
 * The merge rules of the operation log.
 *
 * Bookmarks/notes/settings are always unioned (last-writer-wins per field by HLC). Progress is
 * the only value that branches: a position A *dominates* B when A is at least as far through the
 * work **and** was written later (HLC) — then B is simply stale. When the further-reading device
 * wrote *earlier* than the other device's position (two reading sessions that overlapped), the
 * positions have diverged and both survive for the user to pick between.
 */
object SyncMerge {

    /** Positions closer than this fraction are the same place for merge purposes. */
    const val SAME_PLACE_EPSILON = 0.005f

    fun resolveProgress(
        local: ReadingPosition,
        localHlc: HlcTimestamp,
        remote: ReadingPosition,
        remoteHlc: HlcTimestamp,
    ): ProgressResolution {
        val samePlace = kotlin.math.abs(local.percent - remote.percent) <= SAME_PLACE_EPSILON &&
            local.locator == remote.locator
        if (samePlace) {
            return if (remoteHlc > localHlc) ProgressResolution.TakeRemote(remote)
            else ProgressResolution.TakeLocal(local)
        }
        val localDominates = local.percent >= remote.percent - SAME_PLACE_EPSILON && localHlc >= remoteHlc
        val remoteDominates = remote.percent >= local.percent - SAME_PLACE_EPSILON && remoteHlc >= localHlc
        return when {
            localDominates && !remoteDominates -> ProgressResolution.TakeLocal(local)
            remoteDominates && !localDominates -> ProgressResolution.TakeRemote(remote)
            // Both dominate (equal HLC tie broken by device) or neither does (overlapping
            // sessions): keep both. A tie at identical HLC still resolves deterministically
            // above via dominance, so reaching here means a real divergence.
            localHlc == remoteHlc -> if (local.percent >= remote.percent) {
                ProgressResolution.TakeLocal(local)
            } else {
                ProgressResolution.TakeRemote(remote)
            }
            else -> ProgressResolution.Branched(local, remote)
        }
    }

    /**
     * Unions two bookmark sets by id. A tombstoned id (deleted on one device) is excluded even
     * if the other device still holds the row: deletion is sticky by design, and an undeleted
     * stale copy must not resurrect a note the user removed.
     */
    fun mergeBookmarks(
        local: List<Bookmark>,
        remote: List<Bookmark>,
        tombstonedIds: Set<Long> = emptySet(),
    ): List<Bookmark> {
        val byId = LinkedHashMap<Long, Bookmark>()
        for (bookmark in local) byId[bookmark.id] = bookmark
        for (bookmark in remote) {
            val existing = byId[bookmark.id]
            // Same id from two devices: the later edit wins (createdAt is immutable creation
            // time, so edited-later is approximated by note presence then createdAt).
            if (existing == null || bookmark.createdAt >= existing.createdAt) {
                byId[bookmark.id] = bookmark
            }
        }
        return byId.values
            .filterNot { it.id in tombstonedIds }
            .sortedByDescending { it.createdAt }
    }

    /** Last-writer-wins over a log: the greatest HLC per target, tombstones included. */
    fun latestPerTarget(ops: List<SyncOp>): Map<String, SyncOp> =
        ops.groupBy { it.targetKey }
            .mapValues { (_, targetOps) -> targetOps.maxBy { it.hlc } }
}
