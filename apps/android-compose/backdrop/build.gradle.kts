// :backdrop — Liquid Glass effect library for Jetpack Compose.
//
// Vendored from https://github.com/Kyant0/AndroidLiquidGlass (module `backdrop`,
// Apache-2.0) so EGLS builds the liquid glass material straight from the
// upstream source instead of pulling a prebuilt Maven artifact. Only the
// Android sources are kept: the Kotlin Multiplatform expect/actual pairs of
// the original module were folded into plain declarations (see RuntimeShader.kt).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.kyant.backdrop"
    compileSdk {
        version = release(37) {
            // Upstream targets API 37.2 (AGSL / graphics layer APIs).
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        minSdk = 29
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    // Exposed as `api`: drawBackdrop() puts Compose and kyant shapes types in
    // its public signature, so every consumer needs them on the compile classpath.
    api(libs.compose.ui)
    api(libs.compose.foundation)
    api(libs.compose.ui.graphics)
    api(libs.kyant.shapes)
    // kyant shapes' POM asks for JetBrains Compose 1.12.0; align the alias to
    // the 1.13.0 line the app already uses (same classes as androidx.compose
    // 1.13.0, so only one copy ends up in the APK).
    api("org.jetbrains.compose.ui:ui:1.13.0")
    // @Language("AGSL") annotations on the runtime shader helpers.
    implementation("org.jetbrains:annotations:26.1.0")
}
