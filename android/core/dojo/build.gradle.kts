plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures`
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.test {
    // Set by infrastructure/dojo-test. Without it, the tests that need a real Dojo are skipped.
    inputs.property("DOJO_TEST", providers.environmentVariable("DOJO_TEST").orElse(""))
    testLogging.showStandardStreams = true
}

dependencies {
    api(libs.coroutines.core)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.bitcoin)
    implementation(libs.tor.runtime)
    implementation(libs.tor.resource)

    testFixturesImplementation(libs.coroutines.core)
    testFixturesImplementation(libs.tor.runtime)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.secp256k1.jvm)
}
