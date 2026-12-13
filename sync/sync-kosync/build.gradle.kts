plugins {
    id("mylibrary.kotlin.library")
}

// Pure-JVM KOReader kosync client: partial-MD5 document identity plus the kosync
// HTTP protocol (register / authorize / push & fetch progress). No Android or
// network-library leakage; the convention plugin already adds
// kotlinx-coroutines-core as `implementation`.
dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
}
