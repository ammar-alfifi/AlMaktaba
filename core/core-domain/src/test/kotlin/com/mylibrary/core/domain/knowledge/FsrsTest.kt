package com.mylibrary.core.domain.knowledge

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Pins the FSRS maths against the published FSRS-4 default weights.
 *
 * The numbers are not round, and that is the point: each expected value below is the result of
 * the textbook formula applied to [Fsrs.DEFAULT_WEIGHTS] by hand, so a transposed weight or a
 * sign flipped in an exponent shows up as a wrong stability rather than as a plausible-looking
 * interval. Tolerances are absolute and generous enough for Float rounding, not for a formula
 * change.
 */
class FsrsTest {

    @Test
    fun `retrievability is 1 immediately and 0 9 at exactly one stability`() {
        assertThat(Fsrs.retrievability(0f, 3f)).isEqualTo(1f)
        assertThat(Fsrs.retrievability(3.17384f, 3.17384f)).isWithin(0.001f).of(0.9f)
    }

    @Test
    fun `retrievability decreases monotonically as elapsed time grows`() {
        val stability = 5f
        val readings = listOf(0f, 1f, 3f, 5f, 10f, 30f).map { Fsrs.retrievability(it, stability) }
        for ((earlier, later) in readings.zipWithNext()) {
            assertThat(later).isLessThan(earlier)
        }
        // No stability means never learned: retrievability is 0, not a division by zero.
        assertThat(Fsrs.retrievability(1f, 0f)).isEqualTo(0f)
    }

    @Test
    fun `interval at 0 9 retention equals the stability`() {
        assertThat(Fsrs.intervalForRetention(3.17384f, 0.9f)).isWithin(0.01f).of(3.17384f)
        // The default retention is 0.9, so omitting it gives the same interval.
        assertThat(Fsrs.intervalForRetention(3.17384f)).isWithin(0.01f).of(3.17384f)
    }

    @Test
    fun `interval grows with stability and shrinks as desired retention rises`() {
        assertThat(Fsrs.intervalForRetention(6f, 0.9f))
            .isGreaterThan(Fsrs.intervalForRetention(3f, 0.9f))
        // Asking to still remember the card at 95% means coming back sooner than at 80%.
        assertThat(Fsrs.intervalForRetention(3f, 0.95f))
            .isLessThan(Fsrs.intervalForRetention(3f, 0.8f))
    }

    @Test
    fun `initial difficulty seeds from the grade and stays in range`() {
        assertThat(Fsrs.initialDifficulty(FsrsGrade.GOOD)).isWithin(0.001f).of(6.1949f)
        assertThat(Fsrs.initialDifficulty(FsrsGrade.EASY)).isWithin(0.001f).of(5.4883f)
        assertThat(Fsrs.initialDifficulty(FsrsGrade.AGAIN)).isWithin(0.001f).of(6.8515f)
        for (grade in FsrsGrade.entries) {
            assertThat(Fsrs.initialDifficulty(grade)).isAtLeast(1f)
            assertThat(Fsrs.initialDifficulty(grade)).isAtMost(10f)
        }
    }

    @Test
    fun `new card stability is the seed weight for its grade`() {
        val expectations = mapOf(
            FsrsGrade.EASY to 15.69105f,
            FsrsGrade.GOOD to 3.17384f,
            FsrsGrade.HARD to 1.18385f,
            FsrsGrade.AGAIN to 0.40255f,
        )
        for ((grade, expected) in expectations) {
            val result = Fsrs.review(FsrsCardState(), grade, nowEpochMs = 1_000L)
            assertThat(result.state.stabilityDays).isWithin(0.001f).of(expected)
            assertThat(result.state.reps).isEqualTo(1)
            assertThat(result.state.lastReviewedAtEpochMs).isEqualTo(1_000L)
            // Failing a brand-new card is a first exposure, not a lapse.
            assertThat(result.state.lapses).isEqualTo(0)
        }
    }

    @Test
    fun `new card intervals order easy over good over hard over again`() {
        val interval = FsrsGrade.entries.associateWith {
            Fsrs.review(FsrsCardState(), it, nowEpochMs = 0L).intervalDays
        }
        assertThat(interval.getValue(FsrsGrade.EASY)).isGreaterThan(interval.getValue(FsrsGrade.GOOD))
        assertThat(interval.getValue(FsrsGrade.GOOD)).isGreaterThan(interval.getValue(FsrsGrade.HARD))
        assertThat(interval.getValue(FsrsGrade.HARD)).isGreaterThan(interval.getValue(FsrsGrade.AGAIN))
    }

    /** A card learned once at GOOD and now being reviewed exactly at its stability. */
    private fun learnedCard(): FsrsCardState = FsrsCardState(
        stabilityDays = 3.17384f,
        difficulty = Fsrs.initialDifficulty(FsrsGrade.GOOD),
        elapsedDays = 3.17384f,
        reps = 1,
    )

    @Test
    fun `reviewing a learned card updates stability per grade`() {
        val state = learnedCard()

        val good = Fsrs.review(state, FsrsGrade.GOOD, nowEpochMs = 0L)
        assertThat(good.state.stabilityDays).isWithin(0.05f).of(6.6898f)
        assertThat(good.state.stabilityDays).isGreaterThan(state.stabilityDays)

        val easy = Fsrs.review(state, FsrsGrade.EASY, nowEpochMs = 0L)
        assertThat(easy.state.stabilityDays).isWithin(0.2f).of(20.001f)
        assertThat(easy.state.stabilityDays).isGreaterThan(good.state.stabilityDays)

        val hard = Fsrs.review(state, FsrsGrade.HARD, nowEpochMs = 0L)
        assertThat(hard.state.stabilityDays).isWithin(0.05f).of(1.5487f)
        assertThat(hard.state.stabilityDays).isLessThan(good.state.stabilityDays)

        val again = Fsrs.review(state, FsrsGrade.AGAIN, nowEpochMs = 0L)
        assertThat(again.state.stabilityDays).isWithin(0.05f).of(1.0485f)
        assertThat(again.state.lapses).isEqualTo(1)
        assertThat(again.state.reps).isEqualTo(2)
    }

    @Test
    fun `next difficulty moves by grade from the good seed`() {
        val seed = Fsrs.initialDifficulty(FsrsGrade.GOOD)
        assertThat(Fsrs.nextDifficulty(seed, FsrsGrade.EASY)).isWithin(0.01f).of(4.7412f)

        val afterAgain = Fsrs.nextDifficulty(seed, FsrsGrade.AGAIN)
        assertThat(afterAgain).isWithin(0.01f).of(9.1023f)
        assertThat(afterAgain).isAtMost(10f)
    }

    @Test
    fun `due date is the last review plus the scheduled interval`() {
        val state = FsrsCardState(
            scheduledDays = 1f,
            reps = 1,
            lastReviewedAtEpochMs = 1_000_000L,
        )
        assertThat(Fsrs.dueAtEpochMs(state)).isEqualTo(1_000_000L + 86_400_000L)
        assertThat(Fsrs.dueAtEpochMs(FsrsCardState())).isNull()
    }

    @Test
    fun `stability and difficulty stay in bounds across repeated reviews`() {
        var state = FsrsCardState()
        var now = 0L
        // Cycle every grade, each time reviewing when the previous interval says the card is due.
        repeat(24) { step ->
            val grade = FsrsGrade.entries[step % FsrsGrade.entries.size]
            val due = state.copy(elapsedDays = state.scheduledDays)
            val result = Fsrs.review(due, grade, nowEpochMs = now)
            state = result.state
            now += 86_400_000L

            assertThat(state.stabilityDays).isAtLeast(Fsrs.MIN_STABILITY_DAYS)
            assertThat(state.difficulty).isAtLeast(1f)
            assertThat(state.difficulty).isAtMost(10f)
            assertThat(result.intervalDays).isGreaterThan(0f)
            assertThat(state.scheduledDays).isEqualTo(result.intervalDays)
            assertThat(state.elapsedDays).isEqualTo(0f)
        }
        assertThat(state.reps).isEqualTo(24)
    }

    @Test
    fun `grade values round-trip and unknown values are rejected`() {
        for (grade in FsrsGrade.entries) {
            assertThat(FsrsGrade.fromValue(grade.value)).isEqualTo(grade)
        }
        try {
            FsrsGrade.fromValue(5)
            throw AssertionError("fromValue(5) should have thrown")
        } catch (expected: IllegalArgumentException) {
            assertThat(expected).hasMessageThat().contains("5")
        }
    }
}
