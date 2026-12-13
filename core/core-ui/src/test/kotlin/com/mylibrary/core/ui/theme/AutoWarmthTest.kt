package com.mylibrary.core.ui.theme

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AutoWarmthTest {

    @Test
    fun middayIsNeutralAndEveningIsWarm() {
        assertThat(AutoWarmth.warmthForHour(12f)).isWithin(0.05f).of(0f)
        assertThat(AutoWarmth.warmthForHour(19f)).isGreaterThan(0.5f)
        assertThat(AutoWarmth.warmthForHour(21f)).isWithin(0.01f).of(1f)
        assertThat(AutoWarmth.warmthForHour(2f)).isWithin(0.01f).of(1f)
    }

    @Test
    fun warmthRampsTowardSunset() {
        val morning = AutoWarmth.warmthForHour(8f)
        val afternoon = AutoWarmth.warmthForHour(16f)
        val sunset = AutoWarmth.warmthForHour(18.5f)
        assertThat(afternoon).isGreaterThan(morning)
        assertThat(sunset).isGreaterThan(afternoon)
        assertThat(sunset).isWithin(0.36f).of(0.35f)
    }

    @Test
    fun hourWraps() {
        assertThat(AutoWarmth.warmthForHour(24f + 12f)).isWithin(0.05f).of(0f)
        assertThat(AutoWarmth.warmthForHour(-1f)).isGreaterThan(0.9f)
    }

    @Test
    fun luxMappingIsLogarithmic() {
        assertThat(AutoWarmth.warmthForLux(500f)).isWithin(0.01f).of(0f)
        assertThat(AutoWarmth.warmthForLux(10f)).isWithin(0.01f).of(1f)
        assertThat(AutoWarmth.warmthForLux(70f)).isGreaterThan(0.4f)
        assertThat(AutoWarmth.warmthForLux(70f)).isLessThan(0.65f)
        assertThat(AutoWarmth.warmthForLux(5000f)).isEqualTo(0f)
    }

    @Test
    fun blendKeepsZeroWarmthIdenticalAndWarmsEvening() {
        val paper = Color(0.98f, 0.96f, 0.90f)
        assertThat(AutoWarmth.blendWarmth(paper, 0f)).isEqualTo(paper)
        val warm = AutoWarmth.blendWarmth(paper, 1f)
        assertThat(warm.blue).isLessThan(paper.blue)
        assertThat(warm.red).isAtLeast(paper.red)
        assertThat(warm.alpha).isEqualTo(paper.alpha)
    }

    @Test
    fun blendClampsOutOfRangeWarmth() {
        val paper = Color.White
        assertThat(AutoWarmth.blendWarmth(paper, 2f)).isEqualTo(AutoWarmth.blendWarmth(paper, 1f))
        assertThat(AutoWarmth.blendWarmth(paper, -1f)).isEqualTo(paper)
    }
}
