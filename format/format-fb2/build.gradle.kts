plugins {
    id("mylibrary.android.library")
}

android {
    namespace = "com.mylibrary.format.fb2"
}

// FictionBook (.fb2 / .fb2.zip) and Word (.docx) decoding: a single XML document for FB2 and a
// word/document.xml inside a zip for DOCX, both parsed with jsoup's XML parser over java.util.zip.
// No Hilt and no Compose here, exactly as in :format:format-epub.
dependencies {
    api(project(":core:core-domain"))
    implementation(project(":core:core-common"))
    implementation(libs.jsoup)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
}
