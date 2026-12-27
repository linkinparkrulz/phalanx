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
    // The address of a local Soroban server. Without it, the tests that need one are skipped.
    inputs.property("SOROBAN_TEST", providers.environmentVariable("SOROBAN_TEST").orElse(""))
    testLogging.showStandardStreams = true
}

dependencies {
    api(project(":core:collaboration"))
    implementation(project(":infrastructure:ashigaru-client"))

    testFixturesImplementation(libs.serialization.json)

    testImplementation(libs.junit)
}
