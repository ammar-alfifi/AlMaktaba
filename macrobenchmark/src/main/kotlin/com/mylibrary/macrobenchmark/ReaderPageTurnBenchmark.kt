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
 * Turning pages in the 100-page CBZ fixture.
 *
 * **Why the journey alternates direction.** The reader persists its position, so a journey that
 * only ever flings forward would reach page 100 during the first iteration and then measure ten
 * iterations of a pager that cannot move — fast, stable and meaningless. Fifty turns forward and
 * fifty back keep every iteration inside the fixture while still exercising the page-turn path
 * (decode, compose, draw) a hundred times.
 *
 * The gesture is a fling rather than a tap because a fling is what the pager's own drag handling
 * has to process, and it is the gesture whose frames the reader actually feels.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class ReaderPageTurnBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun readerPageTurn() = rule.measureRepeated(
        packageName = BenchmarkTarget.PACKAGE,
        metrics = listOf(FrameTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Max)),
        iterations = BenchmarkTarget.ITERATIONS,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.None(),
    ) {
        startActivityAndWait()
        selectFolder(BenchmarkTarget.READER_FOLDER)
        openBenchmarkBook()

        val page = device.wait(
            Until.findObject(By.res(BenchmarkTarget.READER_PAGE)),
            BenchmarkTarget.NODE_TIMEOUT_MS,
        ) ?: error("Reader page container not found after opening the benchmark book.")

        // Inject the gesture with `input swipe` rather than UiAutomator's own APIs. Both
        // `UiObject2.fling` and `UiDevice.swipe` go through `InteractionController`, which waits
        // for a Choreographer frame in the *instrumentation* process; that process has no window,
        // so the wait never completes and a page turn hangs for five seconds (or forever) regardless
        // of how fast the app under test is. The shell `input` command injects the same touch through
        // a separate process, and `FrameTimingMetric` still captures the app's frames.
        val bounds = page.visibleBounds
        val y = bounds.centerY()
        val margin = device.displayWidth / 10
        val left = bounds.left + margin
        val right = bounds.right - margin
        repeat(50) {
            device.executeShellCommand("input swipe $right $y $left $y 100")
            Thread.sleep(60)
        }
        repeat(50) {
            device.executeShellCommand("input swipe $left $y $right $y 100")
            Thread.sleep(60)
        }
    }

    /**
     * Opens the fixture book from the shelf.
     *
     * The reader folder holds only three books, so the fixture is on the first screen once the
     * folder chip is selected. Finding it by its unique Latin title is independent of the app's UI
     * language.
     */
    private fun androidx.benchmark.macro.MacrobenchmarkScope.openBenchmarkBook() {
        var entry = device.wait(
            Until.findObject(By.text(BenchmarkTarget.READER_BOOK_TITLE)),
            5_000,
        )
        if (entry == null) {
            // The fixture is promoted to the top of the folder by the seed script, but a device
            // seeded by hand may have it further down. Scroll the grid rather than fail: the
            // setup frames are not what this journey measures.
            val grid = device.findObject(By.res(BenchmarkTarget.LIBRARY_GRID))
            grid?.setGestureMargin(device.displayWidth / 10)
            for (attempt in 0 until 4) {
                grid?.fling(Direction.DOWN)
                device.waitForIdle()
                entry = device.findObject(By.text(BenchmarkTarget.READER_BOOK_TITLE))
                if (entry != null) break
            }
        }
        requireNotNull(entry) {
            "Benchmark book '${BenchmarkTarget.READER_BOOK_TITLE}' not found. " +
                "Run scripts/seed-library.sh before measuring."
        }
        entry.click()
    }
}
