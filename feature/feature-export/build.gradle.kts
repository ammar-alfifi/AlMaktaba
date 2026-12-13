plugins {
    id("mylibrary.android.library")
}

android {
    namespace = "com.mylibrary.feature.export"
}

// Obsidian (Markdown vault) export: pure Markdown generation over the annotation/flashcard
// repositories. No Android UI lives here — the SAF write of the generated files is the host
// app's job (see :app-personal), so the Markdown itself stays JVM-testable.
dependencies {
    api(project(":core:core-domain"))
    implementation(project(":core:core-common"))

    testImplementation(libs.junit)
    testImplementation(libs.truth)
}
