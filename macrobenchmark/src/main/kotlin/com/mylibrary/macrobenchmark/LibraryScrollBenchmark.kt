package com.mylibrary.macrobenchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Scrolling the 1205-book shelf.
 *
 * Six flings per iteration, each followed by `waitForIdle()`, so the metric covers the frames the
 * user actually sees while the grid is moving — including the ones spent composing and measuring
 * newly visible cards. `FrameTimingMetric` reports P50/P90/P99 of `frameDurationCpuMs` and the
 * count of frames that overran the deadline, which is where jank lives.
 *
 * The gesture margin is a tenth of the display width: a fling that starts at the very edge is
 * interpreted by the system as a back gesture on gesture-navigation devices, and the shelf would
 * never move.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class LibraryScrollBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun libraryScroll() = rule.measureRepeated(
        packageName = BenchmarkTarget.PACKAGE,
        metrics = listOf(FrameTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Max)),
        iterations = BenchmarkTarget.ITERATIONS,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.None(),
    ) {
        startActivityAndWait()
        selectFolder(BenchmarkTarget.SCROLL_FOLDER)
        val grid = device.wait(
            Until.findObject(By.res(BenchmarkTarget.LIBRARY_GRID)),
            BenchmarkTarget.NODE_TIMEOUT_MS,
        ) ?: error("Library grid not found. Seed the device with scripts/seed-library.sh first.")

        grid.setGestureMargin(device.displayWidth / 10)
        repeat(6) {
            grid.fling(Direction.DOWN)
            device.waitForIdle()
        }
    }
}
