import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.library)
}

/** Builds the Rust library for phones, one folder per processor type. */
abstract class BuildForAndroid : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val rust: DirectoryProperty
    @get:Internal abstract val ndk: DirectoryProperty
    @get:Input abstract val ndkVersion: Property<String>
    @get:Input abstract val minSdk: Property<Int>
    @get:OutputDirectory abstract val output: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun build() {
        val host = if (System.getProperty("os.name").startsWith("Mac")) "darwin-x86_64" else "linux-x86_64"
        val tools = ndk.get().asFile.resolve("toolchains/llvm/prebuilt/$host/bin")
        val processors = mapOf("arm64-v8a" to "aarch64-linux-android", "x86_64" to "x86_64-linux-android")
        exec.exec {
            workingDir(rust)
            commandLine(listOf("cargo", "build", "--release", "--locked", "--lib") + processors.values.flatMap { listOf("--target", it) })
            environment("ANDROID_NDK_ROOT", ndk.get().asFile.path)
            // OpenSSL's own build looks for the compiler here.
            environment("PATH", "$tools:${System.getenv("PATH")}")
            for (target in processors.values) {
                val name = target.replace('-', '_')
                val clang = tools.resolve("$target${minSdk.get()}-clang").path
                environment("CC_$name", clang)
                environment("CXX_$name", "$clang++")
                environment("AR_$name", tools.resolve("llvm-ar").path)
                environment("RANLIB_$name", tools.resolve("llvm-ranlib").path)
                environment("CARGO_TARGET_${name.uppercase()}_LINKER", clang)
            }
        }
        files.sync {
            for ((folder, target) in processors) {
                from(rust.file("target/$target/release/libphalanx_signer.so")) { into(folder) }
            }
            into(output)
        }
    }
}

/** Builds the library for this computer, for the tests, and writes its Kotlin interface. */
abstract class BuildForHost : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val rust: DirectoryProperty
    @get:OutputDirectory abstract val library: DirectoryProperty
    @get:OutputDirectory abstract val kotlin: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun build() {
        val name = System.mapLibraryName("phalanx_signer")
        exec.exec {
            workingDir(rust)
            commandLine("cargo", "build", "--locked", "-p", "phalanx-signer", "-p", "bindgen")
        }
        files.sync {
            from(rust.file("target/debug/$name"))
            into(library)
        }
        files.delete { delete(kotlin) }
        exec.exec {
            workingDir(rust)
            commandLine(
                "target/debug/bindgen", "generate", "--library", library.file(name).get().asFile.path,
                "--language", "kotlin", "--no-format", "--out-dir", kotlin.get().asFile.path,
            )
        }
    }
}

android {
    namespace = "app.phalanx.signer"
    ndkVersion = "28.2.13676358"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }
    testFixtures {
        enable = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val rustFolder: Directory = rootProject.layout.projectDirectory.dir("../rust")
val rustSources = fileTree(rustFolder) {
    include("Cargo.toml", "Cargo.lock", "*/Cargo.toml", "*/uniffi.toml", "*/src/**")
}

val buildForAndroid = tasks.register<BuildForAndroid>("buildSignerForAndroid") {
    sources.from(rustSources)
    rust.set(rustFolder)
    ndk.set(androidComponents.sdkComponents.ndkDirectory)
    ndkVersion.set(android.ndkVersion)
    minSdk.set(26)
}

val buildForHost = tasks.register<BuildForHost>("buildSignerForHost") {
    sources.from(rustSources)
    rust.set(rustFolder)
    library.set(layout.buildDirectory.dir("signer/host"))
    // Cargo allows one build at a time in a folder.
    mustRunAfter(buildForAndroid)
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildForAndroid, BuildForAndroid::output)
        variant.sources.kotlin?.addGeneratedSourceDirectory(buildForHost, BuildForHost::kotlin)
    }
}

/** Lets the tests of other modules run the real library on this computer. */
configurations.consumable("hostLibrary") {
    outgoing.artifact(buildForHost.flatMap { it.library })
}

tasks.withType<Test>().configureEach {
    val library = buildForHost.flatMap { it.library }
    inputs.dir(library).withPathSensitivity(PathSensitivity.RELATIVE)
    jvmArgumentProviders.add { listOf("-Djna.library.path=${library.get().asFile.path}") }
}

dependencies {
    api(libs.coroutines.core)
    implementation(variantOf(libs.jna) { artifactType("aar") })
    testImplementation(libs.jna)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
