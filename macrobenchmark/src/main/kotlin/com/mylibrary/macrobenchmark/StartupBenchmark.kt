package com.mylibrary.macrobenchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold startup: process not running → library on screen.
 *
 * `CompilationMode.None()` is the honest *before* state. It measures a release build that has been
 * installed but never AOT-compiled, which is what a user gets on the first launch after an update.
 * Stage 1 switches this to `CompilationMode.Partial(BaselineProfileMode.Require)` once a baseline
 * profile exists; comparing the two is the whole point of that stage.
 *
 * `StartupTimingMetric` reports both `timeToInitialDisplayMs` (first frame) and
 * `timeToFullDisplayMs` (the app called `reportFullyDrawn()`). The app calls it when the persisted
 * settings have loaded and the shelf is actually composed, so the second number is the one that
 * includes the work the user waits for.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun coldStartup() = rule.measureRepeated(
        packageName = BenchmarkTarget.PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        iterations = BenchmarkTarget.ITERATIONS,
        startupMode = StartupMode.COLD,
        compilationMode = CompilationMode.None(),
    ) {
        pressHome()
        startActivityAndWait()
        // The library grid is the app's first real content. Waiting for it keeps the measurement
        // from ending before the shelf has painted, which would report a fast startup that the
        // user never sees.
        device.wait(Until.hasObject(By.res(BenchmarkTarget.LIBRARY_GRID)), BenchmarkTarget.NODE_TIMEOUT_MS)
    }
}
