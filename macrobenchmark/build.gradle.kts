plugins {
    id("mylibrary.android.test")
}

/**
 * The macrobenchmark harness.
 *
 * A `com.android.test` module: it builds an instrumentation APK that drives the real `:app` and
 * records frame and startup timings. It is never part of the shipped application.
 *
 * `targetProjectPath` points at `:app`, and the `benchmark` build type below has the same name as
 * the app's, which is how AGP pairs the test APK with the app variant it measures. The test APK
 * itself is debuggable (it is a test), while the app's `benchmark` variant is not — a debuggable
 * target makes `androidx.benchmark` refuse to run.
 */
android {
    namespace = "com.mylibrary.macrobenchmark"

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    defaultConfig {
        // `androidx.benchmark` refuses to measure an emulator, and that refusal is correct: the
        // performance plan requires a physical device. The suppression is opt-in so a smoke test
        // can still prove the harness works, while a normal run keeps the guard. The collector
        // marks any emulator result `authoritative: false` regardless.
        if (providers.gradleProperty("benchmark.suppressEmulator").isPresent) {
            testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
        }

        // Changing this argument forces `connectedBenchmarkAndroidTest` to run again without
        // `--rerun-tasks`, which would reinstall the target app and wipe its seeded library.
        // It is passed to instrumentation as metadata only; no journey reads it.
        testInstrumentationRunnerArguments["perf.runId"] =
            providers.gradleProperty("perf.runId").getOrElse("1")
    }

    buildTypes {
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
}

dependencies {
    implementation(libs.androidx.test.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}
