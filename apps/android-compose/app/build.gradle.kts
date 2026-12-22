// EGLS application module: Jetpack Compose UI + Liquid Glass (:backdrop).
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
            // AndroidLiquidGlass (:backdrop module) requires API 37.2 metadata.
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.aaii.launcher"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        // Local development key shared with the earlier python packaging path.
        create("egls") {
            storeFile = repoRoot.resolve(".android-tools/development.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // Release + R8: shrunk, optimized and resource-pruned. This is what
            // ships: smaller dex, faster cold start, no debug hooks.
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
            // SDL3's Android bootstrap (org.libsdl.app.SDLActivity) — the pinned
            // vendor copy, identical to what the python packaging path used.
            java.srcDir("../../../vendor/sdl3/android-project/app/src/main/java")
            // Compatibility profiles, fallback fonts and open-source licenses.
            assets.srcDir("../../../assets")
            // AliceSoft runtime engine data (AliceHub release): shaders, fonts, MIDI data.
            assets.srcDir("../../../vendor/alicehub/assets")
            assets.srcDir(generatedAssetsDir)
            // SystemNNN-Emberfall runtime (GPL-2.0-only): player Java sources + resources.
            java.srcDir("../../../vendor/systemnnn/java")
            res.srcDir("../../../vendor/systemnnn/res")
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
    // Liquid Glass: built from the vendored Kyant0/AndroidLiquidGlass source
    // (the local :backdrop module) instead of a prebuilt Maven artifact.
    implementation(project(":backdrop"))
    implementation(libs.kyant.shapes)
}

// ---------------------------------------------------------------------------
// Native libraries: libmain.so (self-developed Windows runtime + SDL launcher)
// and libSDL3.so come from the CMake build tree, libc++_shared.so from the NDK.
// ---------------------------------------------------------------------------
val ndkDir = File(System.getenv("ANDROID_HOME") ?: "/home/user/android-sdk", "ndk/27.2.12479018")

val syncNativeLibs = tasks.register<Sync>("syncNativeLibs") {
    group = "egls"
    description = "Copies the prebuilt ARM64 native libraries into jniLibs."
    from(repoRoot.resolve("build/android-sdl3/libmain.so"))
    from(repoRoot.resolve("build/android-sdl3/sdl3/libSDL3.so"))
    from(ndkDir.resolve("toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so"))
    // AliceSoft runtime (AliceHub release, GPL v2): SDL2 + system3 / xsystem35 / xsystem4.
    from(repoRoot.resolve("vendor/alicehub/libs/arm64-v8a"))
    // YU-RIS runtime (yuris-kernel): libyu_host_android.so (JSON driven host API).
    from(repoRoot.resolve("vendor/yuris/android/arm64-v8a"))
    // SystemNNN runtime (SystemNNN-Emberfall): libsystemnnn.so single library.
    from(repoRoot.resolve("vendor/systemnnn/libs/arm64-v8a"))
    // Ethornell / BGI runtime (openbgi): libopenbgi_host.so JNI host.
    from(repoRoot.resolve("vendor/openbgi/android/arm64-v8a"))
    // CMVS / CVNS runtime (cmvs-rs): libcmvs_host.so JNI host.
    from(repoRoot.resolve("vendor/cmvs/android/arm64-v8a"))
    into(generatedJniLibsDir.resolve("arm64-v8a"))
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