package com.mylibrary.feature.reader

import com.google.common.truth.Truth.assertThat
import com.mylibrary.core.domain.model.BubbleRegion
import org.junit.Test

class ReaderIntelligenceTest {

    // ---------- DialogueAttribution ----------

    @Test
    fun arabicQuoteBeforeSpeechVerb() {
        val segments = DialogueAttribution.attributeChapterText(
            "قال أحمدُ: «الكتابُ عندي فوقَ الرفِّ». ثم ابتسمَ وخرجَ من الغرفةِ بهدوءٍ تامّ.",
        )
        val dialogue = segments.single { it.speaker != null }
        assertThat(dialogue.speaker).isEqualTo("أحمد")
        assertThat(dialogue.text).isEqualTo("الكتابُ عندي فوقَ الرفِّ")
        assertThat(segments.any { it.speaker == null && "ابتسم" in it.text }).isTrue()
    }

    @Test
    fun arabicQuoteAfterSpeechVerb() {
        val segments = DialogueAttribution.attributeChapterText(
            "«سأعودُ قبلَ الغروبِ» قالتْ سارةُ وهي تنظرُ إلى البحرِ.",
        )
        val dialogue = segments.single { it.speaker != null }
        assertThat(dialogue.speaker).isEqualTo("سارة")
        assertThat(dialogue.text).isEqualTo("سأعودُ قبلَ الغروبِ")
    }

    @Test
    fun englishSaidAfterQuote() {
        val segments = DialogueAttribution.attributeChapterText(
            "\"I will return before sunset,\" said Mary looking at the sea.",
        )
        val dialogue = segments.single { it.speaker != null }
        assertThat(dialogue.speaker).isEqualTo("Mary")
    }

    @Test
    fun unattributedQuoteStaysDialogueWithUnknownSpeaker() {
        val segments = DialogueAttribution.attributeChapterText(
            "صرخَ في وجهِهِ: «اخرجْ من هنا الآنَ!»",
        )
        // A speech verb with no name after it must not invent one.
        assertThat(segments.filter { it.text.contains("اخرج") }.single().speaker).isNull()
    }

    @Test
    fun dashParagraphContinuesLastSpeaker() {
        val segments = DialogueAttribution.attribute(
            listOf(
                "قال عمرُ: «هيا بنا نذهبُ الآنَ».",
                "— بل نمكثُ هنا قليلاً بعد.",
            ),
        )
        val dash = segments.last()
        assertThat(dash.text).startsWith("—")
        assertThat(dash.speaker).isEqualTo("عمر")
    }

    @Test
    fun plainNarrationHasNoSpeaker() {
        val segments = DialogueAttribution.attributeChapterText("كانَ اليومُ مشمساً والسماءُ صافيةً تماماً.")
        assertThat(segments).hasSize(1)
        assertThat(segments.single().speaker).isNull()
    }

    // ---------- BubbleTour ----------

    private fun bubble(id: String, left: Float, top: Float, w: Float = 0.3f, h: Float = 0.15f) =
        BubbleRegion(id = id, pageIndex = 0, readingOrder = 0, left = left, top = top, right = left + w, bottom = top + h)

    @Test
    fun rtlOrderReadsRightBubbleFirst() {
        val right = bubble("r", left = 0.6f, top = 0.1f)
        val left = bubble("l", left = 0.1f, top = 0.1f)
        val lower = bubble("b", left = 0.35f, top = 0.5f)
        val ordered = BubbleTour.order(listOf(left, lower, right), rtl = true)
        assertThat(ordered.map { it.id }).containsExactly("r", "l", "b").inOrder()
        assertThat(ordered.map { it.readingOrder }).containsExactly(0, 1, 2).inOrder()
    }

    @Test
    fun ltrOrderReadsLeftBubbleFirst() {
        val right = bubble("r", left = 0.6f, top = 0.1f)
        val left = bubble("l", left = 0.1f, top = 0.1f)
        val ordered = BubbleTour.order(listOf(right, left), rtl = false)
        assertThat(ordered.map { it.id }).containsExactly("l", "r").inOrder()
    }

    @Test
    fun tourNextAndPrevious() {
        val ordered = BubbleTour.order(
            listOf(bubble("a", 0.6f, 0.1f), bubble("b", 0.1f, 0.1f), bubble("c", 0.3f, 0.5f)),
            rtl = true,
        )
        assertThat(BubbleTour.next(ordered, "a")?.id).isEqualTo("b")
        assertThat(BubbleTour.next(ordered, "c")).isNull()
        assertThat(BubbleTour.previous(ordered, "b")?.id).isEqualTo("a")
        assertThat(BubbleTour.previous(ordered, "a")).isNull()
    }

    @Test
    fun guidedViewportFitsBubbleAndStaysOnPage() {
        val corner = bubble("x", left = 0.0f, top = 0.0f, w = 0.2f, h = 0.1f)
        val viewport = BubbleTour.guidedViewport(corner, pageAspect = 0.7f)
        assertThat(viewport.scale).isAtMost(4f)
        assertThat(viewport.scale).isAtLeast(1f)
        // Viewport half-width must stay inside the page.
        assertThat(viewport.centerX - 0.5f / viewport.scale).isAtLeast(0f)
        assertThat(viewport.centerX + 0.5f / viewport.scale).isAtMost(1f)
    }

    @Test
    fun panelSlicingCutsAtRowGapsOnly() {
        val panels = listOf(
            bubble("1", 0.1f, 0.05f, w = 0.8f, h = 0.25f),
            bubble("2", 0.1f, 0.45f, w = 0.8f, h = 0.25f),
            bubble("3", 0.1f, 0.85f, w = 0.8f, h = 0.1f),
        )
        val slices = PanelSlicing.sliceBoundaries(panels)
        assertThat(slices).hasSize(3)
        assertThat(slices.first().first).isEqualTo(0f)
        assertThat(slices.last().second).isEqualTo(1f)
        // First cut sits in the 0.30..0.45 gap.
        assertThat(slices[0].second).isGreaterThan(0.3f)
        assertThat(slices[0].second).isLessThan(0.45f)
    }

    @Test
    fun panelSlicingIgnoresSmallGutters() {
        val panels = listOf(
            bubble("1", 0.05f, 0.1f, w = 0.4f, h = 0.2f),
            bubble("2", 0.55f, 0.1f, w = 0.4f, h = 0.2f),
        )
        // Side-by-side panels in one row: no horizontal cut.
        assertThat(PanelSlicing.sliceBoundaries(panels)).containsExactly(0f to 1f)
    }

    // ---------- PrefetchPlanner ----------

    @Test
    fun forwardReaderPrefetchesForward() {
        assertThat(PrefetchPlanner.nextPages(listOf(10, 11, 12), totalPages = 100))
            .containsExactly(13, 14, 15, 16, 17).inOrder()
    }

    @Test
    fun backwardReaderPrefetchesBackward() {
        assertThat(PrefetchPlanner.nextPages(listOf(20, 19, 18), totalPages = 100, count = 3))
            .containsExactly(17, 16, 15).inOrder()
    }

    @Test
    fun prefetchStopsAtBookEndThenLooksBack() {
        val pages = PrefetchPlanner.nextPages(listOf(97, 98, 99), totalPages = 100, count = 4)
        // No pages past the end: budget falls back to uncached pages behind (96, 95, ...).
        assertThat(pages).containsExactly(96, 95, 94, 93).inOrder()
    }

    @Test
    fun prefetchNeverDuplicatesOrLeavesBook() {
        val pages = PrefetchPlanner.nextPages(listOf(0, 1), totalPages = 3, count = 5)
        assertThat(pages).hasSize(1)
        assertThat(pages.single()).isEqualTo(2)
    }

    @Test
    fun budgetKeepsPrefixAndAtLeastOne() {
        val pages = PrefetchPlanner.withinBudget(
            pages = listOf(1, 2, 3, 4),
            sizeOf = { 100L },
            budgetBytes = 250L,
        )
        assertThat(pages).containsExactly(1, 2).inOrder()
        val single = PrefetchPlanner.withinBudget(listOf(9), sizeOf = { 10_000L }, budgetBytes = 1L)
        assertThat(single).containsExactly(9)
    }
}
