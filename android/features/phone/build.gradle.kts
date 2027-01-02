plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.phalanx.phone"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        minSdk = 26
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

configurations.configureEach {
    // Android has its own.
    exclude(group = "org.json", module = "json")
}

dependencies {
    api(project(":core:designsystem"))
    api(project(":core:dojo"))
    api(project(":features:backup"))
    api(project(":features:proposals"))
    api(project(":features:walletcreation"))
    api(project(":infrastructure:soroban"))
    api(libs.activity.compose)
    api(libs.lifecycle.runtime.compose)
    api(libs.lifecycle.viewmodel.compose)
    implementation(libs.secp256k1.android)
    // Shows the camera's picture. The codes are read on the phone itself, by ZXing and without Google's services.
    implementation(libs.camera.camera2)
    implementation(libs.camera.view)
    implementation(libs.zxing)
    testImplementation(libs.junit)
    testImplementation(libs.secp256k1.jvm)
}
