plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.phalanx.signingtest"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        // Neither the demo nor any future release, so no other app can update into these keys.
        applicationId = "app.phalanx.signingtest"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // Strips the native library.
    ndkVersion = "28.2.13676358"
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        warningsAsErrors = true
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "3g"
            it.systemProperty("robolectric.graphicsMode", "NATIVE")
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            // Saves pictures of the screens in build/screens.
            it.systemProperty("roborazzi.test.record", "true")
        }
    }
}

val hostLibrary = configurations.dependencyScope("hostLibrary")
val hostLibraryFolder = configurations.resolvable("hostLibraryFolder") { extendsFrom(hostLibrary.get()) }

tasks.withType<Test>().configureEach {
    val library: FileCollection = hostLibraryFolder.get()
    inputs.files(library).withPathSensitivity(PathSensitivity.RELATIVE)
    jvmArgumentProviders.add { listOf("-Djna.library.path=${library.singleFile.path}") }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:signer"))
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    debugImplementation(libs.compose.test.manifest)

    hostLibrary(project(path = ":core:signer", configuration = "hostLibrary"))
    testImplementation(testFixtures(project(":core:signer")))
    testImplementation(libs.jna)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test.junit4)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test.junit4)
}
