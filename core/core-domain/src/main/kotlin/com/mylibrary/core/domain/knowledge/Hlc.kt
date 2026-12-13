package com.mylibrary.core.domain.knowledge

/**
 * A hybrid logical clock timestamp (HLC): wall-clock milliseconds plus a logical counter and the
 * originating device.
 *
 * Sync conflict resolution must never trust a single device's wall clock — clocks drift and get
 * set wrong, and a wrong clock silently deletes the *newer* reading position (PLAN §7). HLC gives
 * a total order that stays close to wall time: [observe] pulls the local clock past any remote
 * timestamp it has seen, so causal order is preserved even when a device clock is behind.
 *
 * The server timestamp, when a transport provides one, is still recorded separately as the
 * external reference; HLC is the ordering authority *between devices*.
 */
data class HlcTimestamp(
    val physicalMs: Long,
    val counter: Int,
    val deviceId: String,
) : Comparable<HlcTimestamp> {
    /** `physical.counter.deviceId` — [deviceId] must not contain '.', enforced by the clock. */
    override fun toString(): String = "$physicalMs.$counter.$deviceId"

    override fun compareTo(other: HlcTimestamp): Int =
        compareValuesBy(this, other, HlcTimestamp::physicalMs, HlcTimestamp::counter, HlcTimestamp::deviceId)

    companion object {
        /** Parses [toString] output; `null` when malformed. */
        fun parse(text: String): HlcTimestamp? {
            val parts = text.split('.', limit = 3)
            if (parts.size != 3) return null
            val physical = parts[0].toLongOrNull() ?: return null
            val counter = parts[1].toIntOrNull() ?: return null
            if (parts[2].isEmpty()) return null
            return HlcTimestamp(physical, counter, parts[2])
        }
    }
}

/**
 * A per-device HLC generator. Thread-safe; callers keep one instance per device identity.
 *
 * [deviceId] is sanitised to `[A-Za-z0-9_-]` so the string form stays parseable.
 */
class HybridLogicalClock(
    deviceId: String,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
) {
    val deviceId: String = deviceId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "device" }

    private var lastPhysicalMs: Long = 0L
    private var lastCounter: Int = 0

    /** A fresh timestamp strictly greater than every timestamp this clock has issued or seen. */
    @Synchronized
    fun now(): HlcTimestamp {
        val wall = wallClockMs()
        return if (wall > lastPhysicalMs) {
            lastPhysicalMs = wall
            lastCounter = 0
            HlcTimestamp(wall, 0, deviceId)
        } else {
            lastCounter += 1
            HlcTimestamp(lastPhysicalMs, lastCounter, deviceId)
        }
    }

    /**
     * Folds a remote timestamp into this clock (Lamport's rule): afterwards [now] is strictly
     * greater than [remote], whatever this device's wall clock believes.
     */
    @Synchronized
    fun observe(remote: HlcTimestamp): HlcTimestamp {
        val wall = wallClockMs()
        val physical = maxOf(wall, lastPhysicalMs, remote.physicalMs)
        lastCounter = when {
            physical == lastPhysicalMs && physical == remote.physicalMs ->
                maxOf(lastCounter, remote.counter) + 1
            physical == lastPhysicalMs -> lastCounter + 1
            physical == remote.physicalMs -> remote.counter + 1
            else -> 0
        }
        lastPhysicalMs = physical
        return HlcTimestamp(physical, lastCounter, deviceId)
    }
}
