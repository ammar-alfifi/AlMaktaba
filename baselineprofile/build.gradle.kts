plugins {
    id("mylibrary.android.test")
}

/**
 * The baseline-profile generator.
 *
 * Stage 0 creates the module and the journey; Stage 1 applies the `androidx.baselineprofile`
 * plugin, wires generation into CI and packages the resulting profile into the APK. Keeping the
 * module separate from `:macrobenchmark` matters: the generator runs once per release and is
 * allowed to be slow, while the benchmark runs on every performance gate and must stay short.
 */
android {
    namespace = "com.mylibrary.baselineprofile"

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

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
