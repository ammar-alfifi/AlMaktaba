import com.android.build.api.dsl.LibraryExtension
import com.mylibrary.buildlogic.configureMyLibraryAndroid

/**
 * Convention plugin for every `com.android.library` module in MyLibrary.
 *
 * Usage: `plugins { id("mylibrary.android.library") }` plus an explicit `namespace`.
 *
 * Note there is deliberately no `org.jetbrains.kotlin.android` plugin: since AGP 9 the Kotlin
 * plugin is built in and applying the standalone one is an error. Kotlin's `jvmTarget` follows
 * `android.compileOptions.targetCompatibility`, which [configureMyLibraryAndroid] sets, so the
 * Kotlin language level needs no separate configuration.
 *
 * Compose / Hilt / Room are layered on by their own convention plugins, so a pure decoder module
 * never drags in the Compose runtime.
 */
plugins {
    id("com.android.library")
}

extensions.configure<LibraryExtension> { configureMyLibraryAndroid() }

// Unit tests run on a JDK 21 launcher even though bytecode stays at 17: pdfium-android ships
// Java-21-bytecode classes (class file 65), which a JDK 17 test JVM cannot load
// (UnsupportedClassVersionError in :format:format-pdf's mapping tests — PLAN Phase 0's JDK
// contradiction). The launcher falls back to toolchain auto-download in CI-less environments.
tasks.withType<Test>().configureEach {
    javaLauncher.set(
        javaToolchains.launcherFor {
            languageVersion.set(org.gradle.jvm.toolchain.JavaLanguageVersion.of(21))
        },
    )
}
