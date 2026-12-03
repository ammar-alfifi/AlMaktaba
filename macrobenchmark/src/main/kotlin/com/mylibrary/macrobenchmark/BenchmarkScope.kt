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
    var chip = device.wait(Until.findObject(By.text(name)), 3_000)
    if (chip == null) {
        val row = device.findObject(By.res("folder_chips"))
        if (row != null) {
            row.setGestureMargin(device.displayWidth / 10)
            for (direction in listOf(Direction.RIGHT, Direction.LEFT)) {
                row.fling(direction)
                device.waitForIdle()
                chip = device.findObject(By.text(name))
                if (chip != null) break
            }
        }
    }
    chip = chip ?: device.wait(Until.findObject(By.text(name)), BenchmarkTarget.NODE_TIMEOUT_MS)
    requireNotNull(chip) { "Folder chip '$name' not found. Run scripts/seed-library.sh first." }
    chip.click()
    device.waitForIdle()
}
