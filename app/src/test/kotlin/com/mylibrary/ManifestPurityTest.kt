package com.mylibrary

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The core app's purity contract (PLAN §1.1, §8): `:app` declares **no permissions at all** —
 * in particular no `INTERNET` — because everything network-shaped lives in `:app-personal`.
 *
 * This reads the *source* manifest (the unit-test working directory is the `:app` module), and
 * `scripts/check-manifest-purity.sh` repeats the same check in CI so a manifest edit cannot
 * slip through on a path this test did not run. The personal manifest is asserted to *keep*
 * INTERNET: if someone "fixes" the failure by deleting it there, the personal build silently
 * becomes a second core app and every personal feature breaks at runtime instead.
 */
class ManifestPurityTest {

    private fun manifestText(relativePath: String): String {
        // Walk up from the module dir / repo root until the file is found: the working dir is
        // the module in Gradle, but IDEs run tests from the project root.
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val direct = File(dir, relativePath)
            if (direct.exists()) return direct.readText()
            val viaApp = File(dir, "app/$relativePath")
            if (relativePath.startsWith("app/") && viaApp.exists()) return viaApp.readText()
            dir = dir.parentFile
        }
        error("manifest not found: $relativePath (searched upward from ${File("").absolutePath})")
    }

    @Test
    fun coreAppDeclaresNoPermissions() {
        val manifest = manifestText("app/src/main/AndroidManifest.xml")
        assertFalse(
            "the core app must never declare INTERNET (PLAN §1.1) — network features belong in :app-personal",
            manifest.contains("android.permission.INTERNET"),
        )
        assertFalse(
            "the core app declares zero permissions; it works through SAF grants only",
            manifest.contains("<uses-permission"),
        )
    }

    @Test
    fun personalAppKeepsInternetSoSeparationStaysHonest() {
        val manifest = manifestText("app-personal/src/main/AndroidManifest.xml")
        assertTrue(
            "the personal build must keep INTERNET or its sync features silently die",
            manifest.contains("android.permission.INTERNET"),
        )
    }
}
