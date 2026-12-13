package com.mylibrary.feature.reader

import com.mylibrary.core.domain.model.BubbleRegion

/** A guided-view viewport over one page: where to centre, and how far to zoom. */
data class GuidedViewport(
    val centerX: Float,
    val centerY: Float,
    val scale: Float,
)

/**
 * Reading-order mathematics for comic bubbles (PLAN Phase 4.3): the "bubble tour" (next tap =
 * next bubble), guided panel view, and webtoon slicing all stand on one question — *in what order
 * does a reader's eye visit these boxes?*
 *
 * The rule is the one manga readers apply unconsciously: top band first; within a band,
 * right-to-left for RTL manga (the eye starts at the top-right), left-to-right otherwise. Bands
 * are formed by chaining vertically-overlapping boxes, so a tall bubble binds its band-mates
 * rather than every box being its own row.
 */
object BubbleTour {

    fun order(bubbles: List<BubbleRegion>, rtl: Boolean): List<BubbleRegion> {
        if (bubbles.size < 2) return bubbles
        val bands = bandsOf(bubbles)
        val ordered = ArrayList<BubbleRegion>(bubbles.size)
        for (band in bands) {
            ordered += if (rtl) {
                band.sortedWith(compareByDescending<BubbleRegion> { it.centerX }.thenBy { it.top })
            } else {
                band.sortedWith(compareBy<BubbleRegion> { it.centerX }.thenBy { it.top })
            }
        }
        return ordered.mapIndexed { index, bubble -> bubble.copy(readingOrder = index) }
    }

    /** The bubble after [currentId] in an already-ordered list, or `null` at the tour's end. */
    fun next(ordered: List<BubbleRegion>, currentId: String): BubbleRegion? {
        val index = ordered.indexOfFirst { it.id == currentId }
        if (index < 0) return ordered.firstOrNull()
        return ordered.getOrNull(index + 1)
    }

    /** The bubble before [currentId], or `null` at the tour's start. */
    fun previous(ordered: List<BubbleRegion>, currentId: String): BubbleRegion? {
        val index = ordered.indexOfFirst { it.id == currentId }
        if (index <= 0) return null
        return ordered.getOrNull(index - 1)
    }

    /**
     * Guided viewport for [bubble] on a page of aspect [pageAspect] (width/height):
     * zoom so the bubble fills ~80% of the viewport width, clamped to 1x..4x, and keep the
     * viewport inside the page so a corner bubble does not drag in empty margin.
     */
    fun guidedViewport(bubble: BubbleRegion, pageAspect: Float): GuidedViewport {
        val targetBubbleWidthFraction = 0.8f
        val scale = (targetBubbleWidthFraction / bubble.width.coerceAtLeast(0.01f))
            .coerceIn(1f, 4f)
        val halfViewportWidth = 0.5f / scale
        val halfViewportHeight = halfViewportWidth / pageAspect.coerceAtLeast(0.1f)
        val centerX = bubble.centerX.coerceIn(halfViewportWidth, 1f - halfViewportWidth)
        val centerY = bubble.centerY.coerceIn(halfViewportHeight, 1f - halfViewportHeight)
        return GuidedViewport(centerX, centerY, scale)
    }

    private fun bandsOf(bubbles: List<BubbleRegion>): List<List<BubbleRegion>> {
        val sorted = bubbles.sortedBy { it.top }
        val bands = ArrayList<MutableList<BubbleRegion>>()
        var bandBottom = -1f
        for (bubble in sorted) {
            val current = bands.lastOrNull()
            // A bubble joins the running band while it vertically overlaps the band's span;
            // chained overlaps (a tall right bubble, a short left one below it) stay one band.
            if (current == null || bubble.top > bandBottom) {
                bands += mutableListOf(bubble)
                bandBottom = bubble.bottom
            } else {
                current += bubble
                bandBottom = maxOf(bandBottom, bubble.bottom)
            }
        }
        return bands
    }
}

/**
 * Webtoon slicing (PLAN Phase 4.3): where to cut a long page so each slice is one panel row.
 *
 * Cut points sit in the *middle* of vertical gaps between panel rows; gaps smaller than
 * [minGap] (gutters between side-by-side panels) never cut, because webtoon mode scrolls
 * vertically and a horizontal-gutter cut would slice a panel in half.
 */
object PanelSlicing {

    fun sliceBoundaries(
        panels: List<BubbleRegion>,
        minGap: Float = 0.02f,
    ): List<Pair<Float, Float>> {
        if (panels.isEmpty()) return listOf(0f to 1f)
        val rows = BubbleTourOrderRows(panels)
        val cuts = ArrayList<Float>()
        for (i in 0 until rows.size - 1) {
            val gapStart = rows[i].second
            val gapEnd = rows[i + 1].first
            if (gapEnd - gapStart >= minGap) cuts += (gapStart + gapEnd) / 2f
        }
        val boundaries = listOf(0f) + cuts + listOf(1f)
        return boundaries.zipWithNext()
    }

    /** Panel rows as (top, bottom) spans, one per band, in page order. */
    private fun BubbleTourOrderRows(panels: List<BubbleRegion>): List<Pair<Float, Float>> {
        val sorted = panels.sortedBy { it.top }
        val rows = ArrayList<Pair<Float, Float>>()
        for (panel in sorted) {
            val last = rows.lastOrNull()
            if (last == null || panel.top > last.second) {
                rows += panel.top to panel.bottom
            } else {
                rows[rows.lastIndex] = last.first to maxOf(last.second, panel.bottom)
            }
        }
        return rows
    }
}
