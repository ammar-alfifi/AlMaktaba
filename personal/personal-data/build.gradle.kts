plugins {
    id("mylibrary.kotlin.library")
}

// Pure-JVM network/personal-features module. It lives outside `:app` on purpose: the base app
// carries no INTERNET permission, so OPDS/OpenLibrary/web-source/WebDAV traffic belongs here and
// is only linked into a build variant that is allowed to use the network. Nothing Android here.
dependencies {
    implementation(project(":core:core-common"))
    implementation(project(":core:core-domain"))
    implementation(libs.jsoup)
    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
}
