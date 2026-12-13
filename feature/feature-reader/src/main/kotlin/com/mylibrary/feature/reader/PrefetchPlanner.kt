package com.mylibrary.feature.reader

/**
 * Predictive page prefetch (PLAN Adopt table: "Prefetch تنبؤي + كاش بميزانية بايت/قرص", after
 * Mihon's last-five-pages pattern and KOReader's cache).
 *
 * The planner answers one question: *given where the reader has been, which pages should already
 * be decoded before they are asked for?* It learns the reading direction from the last two page
 * views (forward readers keep going forward; a reader who just went backwards is likely
 * re-reading), always biases forward, and never proposes pages outside the book or repeats.
 *
 * The byte budget is applied by the caller through [withinBudget] with the page cache's own
 * size estimates — this planner proposes an order, the cache decides what fits.
 */
object PrefetchPlanner {

    /**
     * The next [count] pages to prefetch after [lastViewed] (most recent last), nearest first.
     * [totalPages] bounds the book; an empty history defaults to forward from page 0.
     */
    fun nextPages(lastViewed: List<Int>, totalPages: Int, count: Int = DEFAULT_COUNT): List<Int> {
        if (totalPages <= 0 || count <= 0) return emptyList()
        val current = lastViewed.lastOrNull() ?: -1
        val direction = directionOf(lastViewed)
        val result = ArrayList<Int>(count)
        val seen = lastViewed.toHashSet()
        var step = 1
        while (result.size < count) {
            val candidate = current + direction * step
            if (candidate !in 0 until totalPages) break
            if (candidate !in seen) result += candidate
            step++
        }
        // Near the end in the reading direction, spend leftover budget looking back over the
        // pages just read (back-navigation is the second-commonest gesture there).
        if (result.size < count) {
            var back = 1
            while (result.size < count) {
                val candidate = current - direction * back
                if (candidate !in 0 until totalPages) break
                if (candidate !in seen && candidate !in result) result += candidate
                back++
            }
        }
        return result
    }

    /** Keeps the prefix of [pages] whose estimated sizes fit [budgetBytes] (never empty when [pages] is not). */
    fun withinBudget(
        pages: List<Int>,
        sizeOf: (Int) -> Long,
        budgetBytes: Long,
    ): List<Int> {
        if (budgetBytes <= 0L) return emptyList()
        val kept = ArrayList<Int>()
        var used = 0L
        for (page in pages) {
            val size = sizeOf(page).coerceAtLeast(0L)
            if (kept.isNotEmpty() && used + size > budgetBytes) break
            kept += page
            used += size
        }
        return kept
    }

    /** +1 forward, -1 backward, from the last two *distinct* views; forward by default. */
    private fun directionOf(lastViewed: List<Int>): Int {
        val distinctTail = lastViewed.distinct().takeLast(2)
        if (distinctTail.size < 2) return 1
        return if (distinctTail[1] >= distinctTail[0]) 1 else -1
    }

    const val DEFAULT_COUNT = 5
}
