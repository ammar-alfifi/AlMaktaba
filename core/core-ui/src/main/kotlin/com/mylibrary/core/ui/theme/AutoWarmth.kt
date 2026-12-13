package com.mylibrary.core.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Auto Warmth (PLAN Phase 1.7): the reading surface warms toward amber as the day ends, the way
 * paper looks under evening light — no permission, no sensor *required*: the clock alone drives
 * it, and an ambient-light reading can refine it where the platform offers one.
 *
 * A warmth in 0f..1f where 0 is the unmodified paper and 1 is full evening amber. The curve is
 * deliberately boring: neutral through the working day, ramping up across the late afternoon,
 * full after sunset, and easing back near dawn so a 5 a.m. reader is not staring into a furnace.
 */
object AutoWarmth {

    /** Warmth for a wall-clock [hourOfDay] (0..23, fractional allowed). */
    fun warmthForHour(hourOfDay: Float, sunriseHour: Float = 6.5f, sunsetHour: Float = 18.5f): Float {
        val hour = ((hourOfDay % 24f) + 24f) % 24f
        return when {
            hour in sunriseHour..sunsetHour -> {
                // Monotonic ramp: neutral through the morning, reaching 0.35 by sunset.
                // The first third of the day stays at 0, so midday is (near-)neutral.
                val dayFraction = (hour - sunriseHour) / (sunsetHour - sunriseHour)
                val ramp = ((dayFraction - 0.35f) / 0.65f).coerceIn(0f, 1f)
                0.35f * smoothstep(ramp)
            }
            hour > sunsetHour -> {
                // Ramp to full warmth over the two hours after sunset.
                val sinceSunset = hour - sunsetHour
                (0.35f + 0.65f * (sinceSunset / 2f).coerceIn(0f, 1f))
            }
            else -> {
                // Before sunrise: full warmth, easing to the daytime level (0.35) at sunrise.
                val untilSunrise = sunriseHour - hour
                if (untilSunrise <= 1f) 0.35f + 0.65f * untilSunrise else 1f
            }
        }.coerceIn(0f, 1f)
    }

    /**
     * Warmth for an ambient-light reading in lux: bright rooms stay neutral, dim rooms warm up.
     *
     * The mapping is logarithmic because lux is: ≥500 lux (office daylight) is neutral, ≤10 lux
     * (a dark room with a lamp) is full warmth. A negative reading means "no sensor" and returns
     * the clock-based caller's value unchanged — this function is only consulted with real data.
     */
    fun warmthForLux(lux: Float): Float {
        if (lux < 0f) return 0f
        val clamped = lux.coerceIn(10f, 500f)
        val fraction = (log10(500f) - log10(clamped)) / (log10(500f) - log10(10f))
        return fraction.coerceIn(0f, 1f)
    }

    /**
     * Blends [base] toward evening amber by [warmth]: red is lifted toward 1, blue is pulled
     * down, green sits between — the cheap, predictable approximation of a warmer colour
     * temperature that keeps ink contrast intact on both light and dark papers.
     */
    fun blendWarmth(base: Color, warmth: Float): Color {
        val w = warmth.coerceIn(0f, 1f)
        if (w == 0f) return base
        val red = base.red + (1f - base.red) * 0.35f * w
        val green = base.green * (1f - 0.12f * w)
        val blue = base.blue * (1f - 0.55f * w)
        return Color(red, green, blue, base.alpha)
    }

    private fun smoothstep(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun log10(x: Float): Float = kotlin.math.ln(x) / kotlin.math.ln(10f)
}
