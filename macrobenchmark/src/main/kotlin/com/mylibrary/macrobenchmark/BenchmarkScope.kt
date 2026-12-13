package com.mylibrary.macrobenchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until

/**
 * Selects a folder chip, scrolling the chip row if the chip is off-screen.
 *
 * The row is a `LazyRow` and the app's default language is Arabic, so it lays out right-to-left and
 * the last folder can sit outside the viewport. A benchmark that assumed the chip was visible would
 * fail on a seeded device for a reason that has nothing to do with performance.
 */
internal fun MacrobenchmarkScope.selectFolder(name: String) {
    // The chip label carries the book count ("1200 bench"), so exact text never matches;
    // containment is the honest selector here. The count is its own node, but containment
    // stays correct either way.
    var chip = device.wait(Until.findObject(By.textContains(name)), 3_000)
    if (chip == null) {
        // Wait for the row itself: with 1200 books the shelf (and its chips) can take seconds
        // to compose on a slow device, and flinging a not-yet-existing row silently skipped
        // the scroll loop entirely — the failure this wait exists to prevent.
        val row = device.wait(
            Until.findObject(By.res("folder_chips")),
            BenchmarkTarget.NODE_TIMEOUT_MS,
        )
        if (row != null) {
            row.setGestureMargin(device.displayWidth / 10)
            // RTL row: later chips overflow to the LEFT, so pulling right reveals them (verified
            // on the almaktaba_bench AVD). LEFT is the LTR-locale fallback.
            for (direction in listOf(Direction.RIGHT, Direction.LEFT)) {
                repeat(4) {
                    if (chip != null) return@repeat
                    row.fling(direction)
                    device.waitForIdle()
                    chip = device.findObject(By.textContains(name))
                }
                if (chip != null) break
            }
        }
    }
    chip = chip ?: device.wait(Until.findObject(By.textContains(name)), BenchmarkTarget.NODE_TIMEOUT_MS)
    requireNotNull(chip) { "Folder chip '$name' not found. Run scripts/seed-library.sh first." }
    chip.click()
    device.waitForIdle()
}
