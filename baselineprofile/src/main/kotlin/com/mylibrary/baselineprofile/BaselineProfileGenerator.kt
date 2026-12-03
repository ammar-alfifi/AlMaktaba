package com.mylibrary.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records the code paths a real session touches, so ART can AOT-compile them at install time.
 *
 * The journey is deliberately the same one the macrobenchmark measures: cold start → shelf →
 * scroll → open a book → turn pages. Stage 1 extends it with search and settings and wires the
 * output into the APK; the shape of the journey is fixed here so the profile and the benchmark
 * cannot drift apart.
 *
 * The resource ids are the app's `testTag`s, exposed as resource ids by the root
 * `testTagsAsResourceId = true`. They are the only stable handles in a minified build.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(
        packageName = "com.mylibrary",
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait()

        val grid = device.wait(Until.findObject(By.res("library_grid")), 20_000)
        grid?.setGestureMargin(device.displayWidth / 10)
        repeat(3) {
            grid?.fling(Direction.DOWN)
            device.waitForIdle()
        }

        val book = device.wait(Until.findObject(By.text("0000_benchmark_100_pages")), 20_000)
        book?.click()

        val page = device.wait(Until.findObject(By.res("reader_page")), 20_000)
        page?.setGestureMargin(device.displayWidth / 10)
        repeat(10) {
            page?.fling(Direction.LEFT)
            device.waitForIdle()
        }
    }
}
