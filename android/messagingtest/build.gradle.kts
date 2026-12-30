plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// For example -Pperson=Alice. Makes an app of its own with that name, so that one phone can hold several people.
val person = providers.gradleProperty("person").orNull

android {
    namespace = "app.phalanx.messagingtest"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        // Its own app, so that its test keys never share storage with a future release.
        applicationId = "app.phalanx.messagingtest" + person?.let { ".${it.lowercase()}" }.orEmpty()
        minSdk = 26
        targetSdk = 37
        versionCode = 8
        versionName = "0.7.0"
        manifestPlaceholders["label"] = person?.let { "$it · Phalanx" } ?: "Phalanx Messages Test"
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
    packaging {
        resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
    // The same three people on a desktop and on Android.
    sourceSets {
        named("test") { kotlin.directories += "src/sharedTest/kotlin" }
        named("androidTest") { kotlin.directories += "src/sharedTest/kotlin" }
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

configurations.configureEach {
    // Android has its own.
    exclude(group = "org.json", module = "json")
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
    implementation(project(":core:dojo"))
    implementation(project(":features:backup"))
    implementation(project(":features:proposals"))
    implementation(project(":features:walletcreation"))
    implementation(project(":infrastructure:soroban"))
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.secp256k1.android)
    debugImplementation(libs.compose.test.manifest)

    hostLibrary(project(path = ":core:signer", configuration = "hostLibrary"))
    testImplementation(testFixtures(project(":core:signer")))
    testImplementation(testFixtures(project(":infrastructure:soroban")))
    testImplementation(libs.jna)
    testImplementation(libs.junit)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.secp256k1.jvm)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test.junit4)

    testImplementation(project(":infrastructure:ashigaru-client"))
    androidTestImplementation(project(":infrastructure:ashigaru-client"))
    androidTestImplementation(testFixtures(project(":infrastructure:soroban")))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
