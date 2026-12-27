// Ashigaru's own source, unchanged. See README.md before touching anything here.
plugins {
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.compileJava {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-nowarn")
}

dependencies {
    // The same versions as Ashigaru Mobile 1.2.0.
    api("org.bouncycastle:bcprov-jdk18on:1.81")
    api("io.reactivex.rxjava2:rxjava:2.2.15")
    implementation("com.google.guava:guava:33.4.8-jre")
    implementation("com.google.protobuf:protobuf-java:3.25.8")
    implementation("commons-codec:commons-codec:1.17.1")
    implementation("org.apache.commons:commons-lang3:3.17.0")
    implementation("org.slf4j:slf4j-api:2.0.17")
    // Android has its own.
    implementation("org.json:json:20240205")
}
