plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

// For example -Pperson=Alice. Makes an app of its own with that name, so that one phone can hold several people.
val person = providers.gradleProperty("person").orNull

android {
    namespace = "app.phalanx.wallet"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        // For testnet only. A release for real Bitcoin needs another one, so that this can never update into it.
        applicationId = "app.phalanx.testnet" + person?.let { ".${it.lowercase()}" }.orEmpty()
        minSdk = 26
        targetSdk = 37
        versionCode = 13
        versionName = "0.12.0"
        manifestPlaceholders["label"] = person?.let { "$it · Yumitori" } ?: "Yumitori Testnet"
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
    lint {
        warningsAsErrors = true
        // Newer versions are a decision to review, not a reason to fail a build.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "3g"
            // Real font and vector rendering in the screenshots.
            it.systemProperty("robolectric.graphicsMode", "NATIVE")
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
        }
    }
}

roborazzi {
    outputDir.set(layout.projectDirectory.dir("screenshots"))
}

configurations.configureEach {
    // Android has its own.
    exclude(group = "org.json", module = "json")
}

dependencies {
    implementation(project(":features:phone"))
    implementation(libs.serialization.json)
    debugImplementation(libs.compose.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.secp256k1.jvm)
    testImplementation(libs.robolectric)
    testImplementation(libs.zxing)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test.junit4)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
