// AaIi application module: Jetpack Compose UI + 自研液态玻璃.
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
            // compileSdk 37.2。
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.aaii.launcher"
        minSdk = 29
        targetSdk = 35
        versionCode = 6
        versionName = "1.0.5"
    }

    signingConfigs {
        // 本地默认用仓库根的开发密钥；CI 可通过 AAII_KEYSTORE 等环境变量覆盖。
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
            // Kirikiroid2 runtime assets (AaIi 自带 krkr2 运行时)。
            assets.srcDir("../../../vendor/kirikiroid2/assets")
            // Kirikiroid2 运行时界面资源（源码 vendor，Java 层暂用预编译 dex，含 cocos2dx）。
            res.srcDir("../../../vendor/kirikiroid2/res")
            assets.srcDir(generatedAssetsDir)
            // AetherSystemNNN runtime (GPL-2.0-only): player Java sources + resources.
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
    // 三主题依赖：Material 3 Expressive / Mochi UI / Miuix
    // Kirikiroid2 预编译 classes（org.tvp / cocos2dx）。注意：.dex 文件依赖会被
    // AGP 静默忽略，必须用 dex2jar 转出的 jar 才能真正进包。
    implementation(files("../../../vendor/kirikiroid2/jar/kirikiroid2.jar"))
}

// ---------------------------------------------------------------------------
// Native libraries (all prebuilt ARM64, committed under vendor/egls/):
// libmain.so (Win64x/Codes32/WineDvlo + SDL launcher), libSDL3.so, libc++_shared.so.
// ---------------------------------------------------------------------------
val syncNativeLibs = tasks.register<Sync>("syncNativeLibs") {
    group = "egls"
    description = "Copies the prebuilt ARM64 native libraries into jniLibs."
    from(repoRoot.resolve("vendor/egls/android/arm64-v8a"))
    // AliceSoft runtime (AliceHub release, GPL v2): SDL2 + system3 / xsystem35 / xsystem4.
    from(repoRoot.resolve("vendor/alicehub/libs/arm64-v8a"))
    // YU-RIS runtime (yuris-kernel): libyu_host_android.so (JSON driven host API).
    from(repoRoot.resolve("vendor/yuris/android/arm64-v8a"))
    // SystemNNN runtime (AetherSystemNNN): libsystemnnn.so single library.
    from(repoRoot.resolve("vendor/systemnnn/libs/arm64-v8a"))
    // Rust 客户端：libaaii_client.so（client/ 源码构建）。
    from(repoRoot.resolve("vendor/client/libs/arm64-v8a"))
    // DvloRust：libdvlorust.so（dvlorust/ 源码构建）。
    from(repoRoot.resolve("vendor/dvlorust/libs/arm64-v8a"))
    // Ethornell / BGI runtime (openbgi): libopenbgi_host.so JNI host.
    from(repoRoot.resolve("vendor/openbgi/android/arm64-v8a"))
    // CMVS / CVNS runtime (cmvs-rs): libcmvs_host.so JNI host.
    from(repoRoot.resolve("vendor/cmvs/android/arm64-v8a"))
    // Kirikiroid2 runtime: libgame/libffmpeg (libSDL2 与 AliceHub 共用，先到为准)。
    from(repoRoot.resolve("vendor/kirikiroid2/android/arm64-v8a")) {
        exclude("libSDL2.so")
    }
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