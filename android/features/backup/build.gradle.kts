plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.phalanx.backup"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF")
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
    api(project(":core:collaboration"))
    api(project(":core:signer"))
    // How far a wallet's addresses are in use.
    api(project(":features:proposals"))
    implementation(libs.serialization.json)

    hostLibrary(project(path = ":core:signer", configuration = "hostLibrary"))
    testImplementation(project(":features:walletcreation"))
    testImplementation(testFixtures(project(":core:collaboration")))
    testImplementation(testFixtures(project(":core:signer")))
    testImplementation(libs.jna)
    testImplementation(libs.junit)
}
