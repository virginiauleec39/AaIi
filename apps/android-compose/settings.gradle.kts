// EGLS — Android launcher for the self-developed Windows runtime.
// Standalone Gradle build: the Compose UI lives in :app, while the shared
// Java game-library classes are compiled straight from ../android/java.
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "EGLS"
// :backdrop is the vendored Kyant0/AndroidLiquidGlass library (Liquid Glass).
include(":app")
include(":backdrop")
