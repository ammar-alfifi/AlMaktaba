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
 * "Open a PDF" / "Open an EPUB" journeys (PLAN Phase 2 acceptance): tap-to-first-page latency
 * and peak memory for the two document families, measured from the tap inside the timed block
 * until the reader page container is on screen.
 *
 * These exist so a future engine swap (MuPDF for pdfium, Readium for jsoup — Spikes S1/S2) has
 * a number to beat: the gate is the 10% regression rule in `scripts/compare-baselines.py`,
 * applied to these journeys exactly like cold startup. They only measure on a seeded device
 * (`scripts/seed-library.sh`); in CI they compile but do not run.
 *
 * Emulator note (almaktaba_bench AVD, verified 2026-12-13): the EPUB journey passes there;
 * the PDF journey's first render of the 2400x3200 fixture page under tracing exceeded the
 * 60s open wait on SwiftShader while opening in <5s untraced — an emulator/tracing artifact,
 * not an app defect, and one more reason authoritative numbers come from a physical device.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class OpenDocumentBenchmark {

    private companion object {
        const val READER_OPEN_TIMEOUT_MS = 120_000L
    }

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun openPdf() = measureOpen(BenchmarkTarget.PDF_BOOK_TITLE)

    @Test
    fun openEpub() = measureOpen(BenchmarkTarget.EPUB_BOOK_TITLE)

    private fun measureOpen(bookTitle: String) = rule.measureRepeated(
        packageName = BenchmarkTarget.PACKAGE,
        metrics = listOf(FrameTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Max)),
        iterations = BenchmarkTarget.ITERATIONS,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.None(),
        setupBlock = {
            startActivityAndWait()
            selectFolder(BenchmarkTarget.READER_FOLDER)
            pressHome()
        },
    ) {
        startActivityAndWait()
        // Unified find-and-open loop. Verified flaky on the emulator AVD (2026-12-13):
        // a node found once can carry bounds from a mid-scroll layout snapshot, so a tap at
        // those coordinates lands wrong (logcat showed the tap executing, the reader never
        // opening, and the *other* fixture's column tapped). Hence: settle, re-find for
        // fresh bounds, shell-tap (UiObject2.click taps intermittently drop on this
        // emulator), wait briefly for the reader, and retry the whole tap while time remains.
        // Slow shell drags scroll the LazyGrid where UiObject2.fling does not (same
        // workaround the page-turn journey uses for pager gestures).
        device.wait(
            Until.findObject(By.res(BenchmarkTarget.LIBRARY_GRID)),
            BenchmarkTarget.NODE_TIMEOUT_MS,
        )
        val centerX = device.displayWidth / 2
        val upperY = device.displayHeight * 35 / 100
        val lowerY = device.displayHeight * 75 / 100
        fun drag(fingerDown: Boolean) {
            val (fromY, toY) = if (fingerDown) upperY to lowerY else lowerY to upperY
            device.executeShellCommand("input swipe $centerX $fromY $centerX $toY 900")
            device.waitForIdle()
        }
        fun titleNode() = device.wait(Until.findObject(By.textContains(bookTitle)), 2_000)

        // Scroll to the very top first (finger down = content down): the reader folder's
        // books are the newest imports, so they sit at the top under the default sort.
        repeat(3) {
            if (titleNode() != null) return@repeat
            drag(fingerDown = true)
        }
        val deadlineNanos = System.nanoTime() + READER_OPEN_TIMEOUT_MS * 1_000_000L
        var opened = false
        while (!opened && System.nanoTime() < deadlineNanos) {
            val node = titleNode()
            if (node == null) {
                drag(fingerDown = false)
                continue
            }
            device.waitForIdle()
            val fresh = device.findObject(By.textContains(bookTitle)) ?: node
            val bounds = fresh.visibleBounds
            device.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}")
            opened = device.wait(
                Until.findObject(By.res(BenchmarkTarget.READER_PAGE)),
                12_000,
            ) != null
        }
        check(opened) {
            "Reader did not open '$bookTitle' within ${READER_OPEN_TIMEOUT_MS}ms " +
                "(find/tap/retry loop exhausted; see logcat)."
        }
        // Leave the reader so the next iteration starts from the shelf, not deep in the book:
        // reopening at the saved position is exactly the journey being measured.
        device.pressBack()
        device.waitForIdle()
    }

}
