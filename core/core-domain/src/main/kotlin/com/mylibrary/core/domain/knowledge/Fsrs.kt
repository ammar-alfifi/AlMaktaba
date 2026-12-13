package com.mylibrary.core.domain.knowledge

import kotlin.math.exp
import kotlin.math.pow

/**
 * How a review went, in the four grades FSRS (Free Spaced Repetition Scheduler) understands.
 *
 * The numeric [value] is the grade as FSRS numbers it — 1 for a lapse up to 4 for an easy
 * recall — and it is also the offset into the weight array used for a card's first stability,
 * so it is persisted alongside (or instead of) the name rather than being an arbitrary id.
 */
enum class FsrsGrade(val value: Int) {
    /** The card was not recalled. For a card that had been learned before, this is a lapse. */
    AGAIN(1),

    /** The card was recalled, but with deliberate effort. */
    HARD(2),

    /** The card was recalled correctly, without much difficulty. */
    GOOD(3),

    /** The card was recalled immediately and effortlessly. */
    EASY(4),
    ;

    companion object {
        /** The grade numbered [v], or an [IllegalArgumentException] if no grade carries that number. */
        fun fromValue(v: Int): FsrsGrade =
            entries.firstOrNull { it.value == v }
                ?: throw IllegalArgumentException("Unknown FsrsGrade value: $v")
    }
}

/**
 * Everything FSRS remembers about one card.
 *
 * [stabilityDays] is the interval, in days, at which recall is expected to have decayed to the
 * target level — it is the card's memory strength in FSRS, not a promise about any particular
 * due date. [difficulty] is the card's intrinsic hardness on FSRS's 1 (easiest) to 10 (hardest)
 * scale; a brand-new card carries 0 in both fields because neither has been measured yet, which
 * is what [isNew] reads.
 *
 * [elapsedDays] is how long the card actually sat since its last review when it was last graded,
 * and [scheduledDays] is the interval that review set. They are kept separately because the
 * scheduler needs the first to score a review and the due date needs the second — a card reviewed
 * early has an elapsed time shorter than the interval it was scheduled for, and conflating the
 * two would read early reviews as forgetfulness.
 */
data class FsrsCardState(
    val stabilityDays: Float = 0f,
    val difficulty: Float = 0f,
    val elapsedDays: Float = 0f,
    val scheduledDays: Float = 0f,
    val reps: Int = 0,
    val lapses: Int = 0,
    val lastReviewedAtEpochMs: Long? = null,
) {
    /** Whether the card has never been reviewed, so its stability and difficulty are seed values. */
    val isNew: Boolean get() = reps == 0
}

/**
 * The outcome of one [Fsrs.review]: the card state the review produced, and the interval in days
 * until the card is next due.
 *
 * The interval is carried separately from [FsrsReviewResult.state]'s `scheduledDays` — they hold
 * the same value, but the caller needs a plain number to schedule the next review with, and
 * digging it out of the state (or recomputing it from the new stability) is a place for the two
 * to drift apart.
 */
data class FsrsReviewResult(
    val state: FsrsCardState,
    val intervalDays: Float,
)

/**
 * The FSRS spaced-repetition scheduler, as pure functions over [FsrsCardState].
 *
 * FSRS models a card with two numbers: a stability, which decays retrievability over time along
 * the forgetting curve `R = (1 + t / (9S))^-1`, and a difficulty, which says how hard the card
 * is to keep stable. Every review grades the card 1–4 ([FsrsGrade]) and both numbers are updated
 * from that grade and from how long the card actually sat. The next interval is the time at
 * which retrievability is expected to fall to the desired retention.
 *
 * The update rules are controlled by a weight array ([DEFAULT_WEIGHTS] is the published FSRS-4
 * default parameter set, 19 weights). Every entry point that takes weights rejects an array with
 * fewer than 17 entries, because the stability update reads up to index 16 — a shorter array
 * would otherwise fail with an index error deep inside the maths rather than at the call that
 * supplied it.
 *
 * This is the FSRS-4 formulation with the "short-term" stability handled the simple way: a
 * success at very high retrievability (reviewed almost immediately) can collapse the computed
 * stability towards zero, and [MIN_STABILITY_DAYS] is the floor that keeps it a usable interval.
 * Callers that review again within the same sitting should expect follow-up intervals near that
 * floor rather than a stability that grows on same-day repetitions.
 */
object Fsrs {

    /** The published FSRS-4 default weights (19 entries). */
    val DEFAULT_WEIGHTS: FloatArray = floatArrayOf(
        0.40255f, 1.18385f, 3.17384f, 15.69105f, 7.1949f, 0.5345f, 1.4604f, 0.0046f, 1.54575f,
        0.1192f, 1.01925f, 1.9395f, 0.11f, 0.29605f, 2.2698f, 0.2315f, 2.9898f, 0.51655f, 0.6621f,
    )

    /** The shortest stability, in days, a review may produce — no card is scheduled sooner than this. */
    const val MIN_STABILITY_DAYS = 0.2f

    private const val MILLIS_PER_DAY = 86_400_000L

    /**
     * The probability of recalling a card after [elapsedDays] at the given [stabilityDays]:
     * `R = (1 + t / (9S))^-1`.
     *
     * A card with no stability has never been learned, so its retrievability is 0 rather than a
     * division by zero. A negative elapsed time is treated as a just-reviewed card (retrievability
     * 1) instead of letting the curve rise above 1.
     */
    fun retrievability(elapsedDays: Float, stabilityDays: Float): Float {
        if (stabilityDays <= 0f) return 0f
        val elapsed = elapsedDays.coerceAtLeast(0f)
        return (1f + elapsed / (9f * stabilityDays)).pow(-1f)
    }

    /**
     * The interval in days at which a card of [stabilityDays] is expected to decay to
     * [desiredRetention]: solving `R = (1 + t / (9S))^-1` for `t` gives `t = 9S(1/R - 1)`.
     *
     * Retention is clamped into 0.5–0.97, because a retention at or below 0 asks for an infinite
     * wait and one above 0.97 asks to review almost daily forever; neither is a scheduling
     * policy. At the default retention of 0.9 the factor `9(1/R - 1)` is exactly 1, so the
     * interval equals the stability. The result is floored at 0.1 days so a very unstable card
     * still gets a positive, schedulable interval — callers wanting a minimum of a full day
     * should clamp at their own layer.
     *
     * A higher retention makes the interval *shorter*: asking to remember the card at 95% means
     * coming back sooner than asking for 80%.
     */
    fun intervalForRetention(stabilityDays: Float, desiredRetention: Float = 0.9f): Float {
        val retention = desiredRetention.coerceIn(0.5f, 0.97f)
        val interval = 9f * stabilityDays * (1f / retention - 1f)
        return interval.coerceAtLeast(0.1f)
    }

    /**
     * A new card's difficulty from its first grade:
     * `D0(G) = clamp(w[4] - exp(w[5] * (G - 3)), 1, 10)`.
     *
     * Harder first grades seed a harder card, and [FsrsGrade.GOOD] — where the exponential is 1 —
     * seeds the plain `w[4] - 1`.
     */
    fun initialDifficulty(grade: FsrsGrade, weights: FloatArray = DEFAULT_WEIGHTS): Float {
        requireWeights(weights)
        return (weights[4] - exp(weights[5] * (grade.value - 3))).coerceIn(1f, 10f)
    }

    /**
     * A new card's stability from its first grade: `S0(G) = w[G - 1]`, so the four grades seed
     * from the first four weights in order.
     */
    fun initialStability(grade: FsrsGrade, weights: FloatArray = DEFAULT_WEIGHTS): Float {
        requireWeights(weights)
        return weights[grade.value - 1].coerceAtLeast(MIN_STABILITY_DAYS)
    }

    /**
     * The difficulty after grading a known card [grade]:
     * `D' = clamp(D - w[6](G - 3), 1, 10)`, damped towards the [FsrsGrade.GOOD] starting
     * difficulty so a single grade cannot move a card its whole span:
     * `clamp(w[7] * D0(GOOD) + (1 - w[7]) * D', 1, 10)`.
     *
     * With the default weights the damping weight is tiny (0.0046), so in practice this is the
     * plain linear update with a small pull back towards the starting difficulty.
     */
    fun nextDifficulty(
        currentDifficulty: Float,
        grade: FsrsGrade,
        weights: FloatArray = DEFAULT_WEIGHTS,
    ): Float {
        requireWeights(weights)
        val delta = currentDifficulty - weights[6] * (grade.value - 3)
        val linear = delta.coerceIn(1f, 10f)
        val damped = weights[7] * initialDifficulty(FsrsGrade.GOOD, weights) +
            (1f - weights[7]) * linear
        return damped.coerceIn(1f, 10f)
    }

    /**
     * The stability after grading [state] [grade].
     *
     * A new card takes its seed stability for the grade and nothing from the forgetting curve,
     * because there is no prior stability to decay. A known card is scored against its actual
     * retrievability `R` at [FsrsCardState.elapsedDays]:
     *
     * - on [FsrsGrade.AGAIN] (a lapse), the post-lapse stability
     *   `w[11] * D^-w[12] * ((S + 1)^w[13] - 1) * exp(w[14] * (1 - R))`, which is built from the
     *   old stability but does not grow with the grade — forgetting is forgetting;
     * - on any recall, `S * exp(w[8]) * (11 - D) * S^-w[9] * (exp(w[10] * (1 - R)) - 1)`, scaled
     *   by `w[15]` for a hard recall and `w[16]` for an easy one. The `(exp(w[10](1 - R)) - 1)`
     *   term is what rewards a card recalled *after* it has decayed: at `R = 1` it is zero, and
     *   the [MIN_STABILITY_DAYS] floor below is what such a same-day success lands on.
     *
     * `D` is the card's stored difficulty; a known card whose difficulty was never recorded
     * (0 or below) falls back to [initialDifficulty] for the grade being given.
     */
    fun nextStability(
        state: FsrsCardState,
        grade: FsrsGrade,
        weights: FloatArray = DEFAULT_WEIGHTS,
    ): Float {
        requireWeights(weights)
        if (state.isNew) return initialStability(grade, weights)

        val stability = state.stabilityDays
        val difficulty = if (state.difficulty > 0f) {
            state.difficulty.coerceIn(1f, 10f)
        } else {
            initialDifficulty(grade, weights)
        }
        val retrievability = retrievability(state.elapsedDays, stability)

        val result = if (grade == FsrsGrade.AGAIN) {
            weights[11] * difficulty.pow(-weights[12]) *
                ((stability + 1f).pow(weights[13]) - 1f) *
                exp(weights[14] * (1f - retrievability))
        } else {
            val hardFactor = if (grade == FsrsGrade.HARD) weights[15] else 1f
            val easyFactor = if (grade == FsrsGrade.EASY) weights[16] else 1f
            stability * exp(weights[8]) * (11f - difficulty) * stability.pow(-weights[9]) *
                (exp(weights[10] * (1f - retrievability)) - 1f) * hardFactor * easyFactor
        }
        return result.coerceAtLeast(MIN_STABILITY_DAYS)
    }

    /**
     * Grades [state] at [nowEpochMs] and returns the successor state and the interval it sets.
     *
     * A new card is seeded ([initialDifficulty] / [initialStability] for [grade]); a known card
     * is updated ([nextDifficulty] / [nextStability]). The interval is
     * [intervalForRetention] of the new stability at [desiredRetention], and the new state's
     * `scheduledDays` is that interval with `elapsedDays` reset to 0, because the clock for the
     * next review starts now.
     *
     * [FsrsGrade.AGAIN] counts as a lapse only on a card that had been reviewed before
     * (`reps > 0`): failing a brand-new card is its first exposure, not a lapse, so `lapses`
     * is unchanged for it while `reps` still advances.
     */
    fun review(
        state: FsrsCardState,
        grade: FsrsGrade,
        nowEpochMs: Long,
        weights: FloatArray = DEFAULT_WEIGHTS,
        desiredRetention: Float = 0.9f,
    ): FsrsReviewResult {
        requireWeights(weights)
        val newDifficulty = if (state.isNew) {
            initialDifficulty(grade, weights)
        } else {
            nextDifficulty(state.difficulty, grade, weights)
        }
        val newStability = nextStability(state, grade, weights)
        val interval = intervalForRetention(newStability, desiredRetention)
        val isLapse = grade == FsrsGrade.AGAIN && state.reps > 0
        val newState = state.copy(
            stabilityDays = newStability,
            difficulty = newDifficulty,
            elapsedDays = 0f,
            scheduledDays = interval,
            reps = state.reps + 1,
            lapses = state.lapses + if (isLapse) 1 else 0,
            lastReviewedAtEpochMs = nowEpochMs,
        )
        return FsrsReviewResult(state = newState, intervalDays = interval)
    }

    /**
     * When [state] is next due, in epoch milliseconds: its last review plus its scheduled
     * interval. `null` for a card that has never been reviewed, which has no due date to speak
     * of — it is due now, and the caller decides what "now" means rather than this function
     * inventing a timestamp for it.
     */
    fun dueAtEpochMs(state: FsrsCardState): Long? {
        val lastReviewed = state.lastReviewedAtEpochMs ?: return null
        return lastReviewed + (state.scheduledDays * MILLIS_PER_DAY.toFloat()).toLong()
    }

    /** Rejects weight arrays too short for the stability update, which reads up to index 16. */
    private fun requireWeights(weights: FloatArray) {
        require(weights.size >= 17) {
            "FSRS weights must contain at least 17 entries, got ${weights.size}"
        }
    }
}
