plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.phalanx.proposals"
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
    // Set by infrastructure/dojo-test. Without it, the test that needs a real Dojo is skipped.
    inputs.property("DOJO_TEST", providers.environmentVariable("DOJO_TEST").orElse(""))
    testLogging.showStandardStreams = true
}

dependencies {
    api(project(":core:collaboration"))
    api(project(":core:dojo"))
    api(project(":core:signer"))

    hostLibrary(project(path = ":core:signer", configuration = "hostLibrary"))
    testImplementation(project(":features:walletcreation"))
    testImplementation(testFixtures(project(":core:collaboration")))
    testImplementation(testFixtures(project(":core:dojo")))
    testImplementation(testFixtures(project(":core:signer")))
    testImplementation(libs.jna)
    testImplementation(libs.junit)
    testImplementation(libs.secp256k1.jvm)
}
