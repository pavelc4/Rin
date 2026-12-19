plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val cargoFile = rootProject.file("../Cargo.toml")

val rinVersionName: String by lazy {
    val explicit = project.findProperty("cargoVersion") as? String
    if (explicit != null) return@lazy explicit.removePrefix("v")
    if (!cargoFile.exists()) return@lazy "0.0.0"
    val match = Regex("""^version\s*=\s*"([^"]+)"""", RegexOption.MULTILINE).find(cargoFile.readText())
    match?.groupValues?.get(1) ?: "0.0.0"
}

val rinVersionCode: Int by lazy {
    val explicit = project.findProperty("versionCode") as? String
    if (explicit != null) return@lazy explicit.toIntOrNull() ?: 1
    val parts = rinVersionName.split(".").map { it.toIntOrNull() ?: 0 }
    when (parts.size) {
        3 -> parts[0] * 10000 + parts[1] * 100 + parts[2]
        2 -> parts[0] * 10000 + parts[1] * 100
        1 -> parts[0] * 10000
        else -> 1
    }
}


val rustBuildEnabled =
    ((project.findProperty("rustBuild") as? String) ?: System.getenv("RIN_RUST_BUILD"))
        ?.let { it != "false" && it != "0" } ?: true

val cargoWorkspaceRoot = rootProject.projectDir.parentFile

val buildRustNative = tasks.register<Exec>("buildRustNative") {
    group = "build"
    description = "Build Rust native libraries for Android with cargo-ndk"
    workingDir = cargoWorkspaceRoot
    val ndkHome = System.getenv("ANDROID_NDK_HOME") ?: System.getenv("ANDROID_NDK_ROOT")
    if (!ndkHome.isNullOrBlank()) environment("ANDROID_NDK_HOME", ndkHome)
    commandLine(
        "bash", "-lc",
        """
        set -euo pipefail
        if ! command -v cargo-ndk >/dev/null 2>&1; then
          echo "cargo-ndk not installed; skipping Rust build and using existing jniLibs"
          exit 0
        fi
        # One cargo-ndk invocation compiles all packages; cargo parallelizes crates.
        cargo ndk \
          -t aarch64-linux-android \
          -t armv7-linux-androideabi \
          -t x86_64-linux-android \
          -o android/app/src/main/jniLibs \
          build -p rin -p rpkg --release --features android
        for target_abi in \
          "aarch64-linux-android:arm64-v8a" \
          "armv7-linux-androideabi:armeabi-v7a" \
          "x86_64-linux-android:x86_64"; do
          target="${'$'}{target_abi%%:*}"
          abi="${'$'}{target_abi#*:}"
          cargo ndk -t "${'$'}target" build -p rpkg --release --bin rpkg --features android
          mkdir -p "android/app/src/main/jniLibs/${'$'}abi"
          cp "target/${'$'}target/release/rpkg" "android/app/src/main/jniLibs/${'$'}abi/librpkg_cli.so"
        done
        """.trimIndent(),
    )
    onlyIf { rustBuildEnabled }
    inputs.files(
        cargoWorkspaceRoot.resolve("Cargo.toml"),
        cargoWorkspaceRoot.resolve("Cargo.lock"),
    )
    inputs.dir(cargoWorkspaceRoot.resolve("src"))
    inputs.dir(cargoWorkspaceRoot.resolve("rpkg/src"))
    outputs.dir(file("src/main/jniLibs"))
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(buildRustNative)
}

android {
    namespace = "com.rin"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.rin"
        minSdk = 24
        targetSdk = 28
        versionCode = rinVersionCode
        versionName = rinVersionName
    }

    // Two APK packages per build: arm64-only (64-bit) plus a universal APK
    // containing every ABI present in jniLibs.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    lint {
        baseline = file("lint-baseline.xml")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
            freeCompilerArgs.addAll(
                "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
                "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            )
        }
    }
    buildFeatures {
        compose = true
    }
    sourceSets {
        getByName("main") {
            jniLibs.srcDir("src/main/jniLibs")
        }
    }
    packagingOptions {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

configurations.configureEach {
    resolutionStrategy.eachDependency {
        // Compose's AGP mapping task asks for a stale Kotlin version; align it with the compiler plugin.
        if (requested.group == "org.jetbrains.kotlin" && requested.name == "compose-group-mapping") {
            useVersion(libs.versions.kotlin.get())
        }
    }
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.libsu.core)
    implementation(libs.libsu.io)
}
