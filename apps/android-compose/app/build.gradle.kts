// AaIi application module: Jetpack Compose UI plus the custom glass drawing.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Repository root (this module lives in <repo>/apps/android-compose/app).
val repoRoot: File = rootProject.projectDir.resolve("../..").canonicalFile
// Staged before packaging: native libraries + SDL3 license files.
val generatedJniLibsDir = layout.buildDirectory.dir("generated/eglsJniLibs").get().asFile
val generatedAssetsDir = layout.buildDirectory.dir("generated/eglsAssets").get().asFile

android {
    namespace = "com.aaii.launcher"
    compileSdk {
        version = release(37) {
            // compileSdk 37.2.
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.aaii.launcher"
        minSdk = 29
        targetSdk = 35
        versionCode = 7
        versionName = "1.0.6"
    }

    signingConfigs {
        // Local builds default to the dev keystore at the repo root. CI can
        // override it with AAII_KEYSTORE and the other AAII_* variables.
        create("egls") {
            storeFile = System.getenv("AAII_KEYSTORE")?.let(::File)
                ?: repoRoot.resolve(".android-tools/development.keystore")
            storePassword = System.getenv("AAII_STORE_PASSWORD") ?: "android"
            keyAlias = System.getenv("AAII_KEY_ALIAS") ?: "androiddebugkey"
            keyPassword = System.getenv("AAII_KEY_PASSWORD") ?: storePassword
        }
    }

    buildTypes {
        release {
            // Release build with R8: shrunk, optimized and resource-pruned.
            // Smaller dex, faster cold start, no debug hooks.
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("egls")
            vcsInfo.include = false
        }
        debug {
            signingConfig = signingConfigs.getByName("egls")
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        getByName("main") {
            // Compose entry points live in this module; the game-library Java
            // classes (ResourceStore, ResourceImporter, GameActivity, ...) are
            // compiled straight from apps/android/java.
            java.srcDir("../../android/java")
            // SDL3's Android bootstrap (org.libsdl.app.SDLActivity), the pinned
            // vendor copy the old python packaging used.
            java.srcDir("../../../vendor/sdl3/android-project/app/src/main/java")
            // xsystem4's SDL2 bootstrap (io.entisgls.sdl2.SDLActivity). SDL2 and
            // SDL3 share a package name, so xsystem4 uses its own; native side
            // already matches the renamed package.
            java.srcDir("../../../vendor/xsystem4/java")
            // Compatibility profiles, fallback fonts and open-source licenses.
            assets.srcDir("../../../assets")
            assets.srcDir(generatedAssetsDir)
            // SystemNNN runtime (GPL-2.0-only): player Java sources + resources.
            java.srcDir("../../../vendor/systemnnn/java")
            res.srcDir("../../../vendor/systemnnn/res")
            // xsystem4 data (shaders and default fonts), unpacked to filesDir
            // and handed to the engine through XSYSTEM4_DATA_DIR.
            assets.srcDir("../../../vendor/xsystem4/data")
            // Prebuilt ARM64 native runtime (synced by syncNativeLibs below).
            jniLibs.srcDir(generatedJniLibsDir)
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            // EGLS ships only the ARM64 runtime (libmain.so / libSDL3.so).
            excludes += arrayOf("lib/armeabi-v7a/**", "lib/x86/**", "lib/x86_64/**")
        }
        resources {
            excludes += arrayOf(
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
                "META-INF/*.version",
                "META-INF/**/LICENSE.txt"
            )
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.graphics)
    // Theme dependencies: Material 3 Expressive / Mochi UI / Miuix.
}

// Native libraries are prebuilt ARM64 and committed under vendor/egls/:
// libmain.so (Win64x/Codes32/WineDvlo + SDL launcher), libSDL3.so,
// libc++_shared.so.
val syncNativeLibs = tasks.register<Sync>("syncNativeLibs") {
    group = "egls"
    description = "Copies the prebuilt ARM64 native libraries into jniLibs."
    from(repoRoot.resolve("vendor/egls/android/arm64-v8a"))
    // YU-RIS runtime (yuris-kernel): libyu_host_android.so (JSON driven host API).
    from(repoRoot.resolve("vendor/yuris/android/arm64-v8a"))
    // SystemNNN runtime: libsystemnnn.so single library.
    from(repoRoot.resolve("vendor/systemnnn/libs/arm64-v8a"))
    // Rust client: libaaii_client.so, built from client/.
    from(repoRoot.resolve("vendor/client/libs/arm64-v8a"))
    // Ethornell / BGI runtime (ethornell-rs): libethornell_mobile.so JNI host.
    from(repoRoot.resolve("vendor/ethornell/android/arm64-v8a"))
    // CMVS / CVNS runtime (cmvs-rs): libcmvs_android.so NativeActivity.
    from(repoRoot.resolve("vendor/cmvs/android/arm64-v8a"))
    // xsystem4 runtime (System4 / AliceSoft): libxsystem4.so + libcglm.so + libc++_shared.so.
    from(repoRoot.resolve("vendor/xsystem4/android/arm64-v8a"))
    into(generatedJniLibsDir.resolve("arm64-v8a"))
    // Several runtimes ship their own libc++_shared.so (egls and yuris both do);
    // any one copy works, so skip duplicates.
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

// SDL3's license and provenance record belong next to the game compatibility
// assets (same layout as the previous python-packaged APKs).
val syncLicenseAssets = tasks.register<Sync>("syncLicenseAssets") {
    group = "egls"
    description = "Stages the SDL3 license and provenance files as bundled assets."
    from(repoRoot.resolve("vendor/sdl3/LICENSE.txt")) { rename { "SDL3.txt" } }
    from(repoRoot.resolve("vendor/sdl3-provenance.json")) { rename { "SDL3-provenance.json" } }
    into(generatedAssetsDir.resolve("licenses"))
}

// Every task that reads the staged directories waits for the two sync tasks.
tasks.configureEach {
    if (name == "syncNativeLibs" || name == "syncLicenseAssets") return@configureEach
    if (name == "preBuild" || name.endsWith("Assets") || name.endsWith("JniLibFolders") ||
        name.endsWith("JniLibs") || name == "mergeReleaseAssets") {
        dependsOn(syncNativeLibs, syncLicenseAssets)
    }
}