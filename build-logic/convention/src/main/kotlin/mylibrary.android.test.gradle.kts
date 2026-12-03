import com.android.build.api.dsl.TestExtension
import com.mylibrary.buildlogic.configureMyLibraryTestAndroid

/**
 * Convention plugin for a `com.android.test` module.
 *
 * Used by `:macrobenchmark` and `:baselineprofile`. Both are instrumentation APKs that drive the
 * real `:app`; neither is a library or an application, so neither applies
 * `mylibrary.android.library` or `mylibrary.android.application`.
 *
 * **`org.jetbrains.kotlin.android` is deliberately absent.** Since AGP 9 Kotlin support is built
 * into the Android plugins, and applying the standalone Kotlin Android plugin is an error rather
 * than a warning. The test modules' Kotlin sources are compiled by AGP's built-in Kotlin, exactly
 * like every other module in this build.
 */
plugins {
    id("com.android.test")
}

extensions.configure<TestExtension> { configureMyLibraryTestAndroid() }
