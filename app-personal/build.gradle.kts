import java.util.Properties

plugins {
    id("mylibrary.android.application")
    id("mylibrary.android.compose")
    id("mylibrary.android.hilt")
}

/**
 * `:app-personal` — the personal host (PLAN §2.1).
 *
 * The same app as `:app` (shared sources below: one codebase, no forked reader), plus:
 *  - a different `applicationId`, so it installs beside the core app;
 *  - the `INTERNET` permission, declared only in this module's manifest;
 *  - the sync/personal modules (`:sync:sync-kosync`, `:personal:personal-data`,
 *    `:feature:feature-export`) that the no-network core must never link.
 *
 * Everything network-dependent is bound in `PersonalModule`; the moment a personal-only
 * library would be pulled into `:app` the purity test (`ManifestPurityTest` + CI grep)
 * fails the build.
 */
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}
val hasReleaseSigning = keystorePropertiesFile.exists()

android {
    // Same namespace as :app on purpose: the shared sources reference `com.mylibrary.R`,
    // and the namespace is only the R/manifest package — the *identity* is applicationId.
    namespace = "com.mylibrary"

    defaultConfig {
        applicationId = "com.mylibrary.personal"
        versionCode = 2
        versionName = "1.0.1-personal"
        vectorDrawables { useSupportLibrary = true }
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    // Share the entire implementation with :app: same Kotlin sources, same resources.
    // This module's own src/main/res (app name, shortcuts) takes precedence where paths collide.
    sourceSets {
        getByName("main") {
            java.srcDirs("src/main/kotlin", "../app/src/main/kotlin")
            kotlin.srcDirs("src/main/kotlin", "../app/src/main/kotlin")
            res.srcDirs("src/main/res", "../app/src/main/res")
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core:core-common"))
    implementation(project(":core:core-ui"))
    implementation(project(":core:core-domain"))
    implementation(project(":core:core-data"))

    implementation(project(":feature:feature-library"))
    implementation(project(":feature:feature-reader"))
    implementation(project(":feature:feature-settings"))
    implementation(project(":feature:feature-search"))

    // Personal-only capabilities (never linked into :app).
    implementation(project(":sync:sync-kosync"))
    implementation(project(":personal:personal-data"))
    implementation(project(":feature:feature-export"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.window)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.compiler)
}
