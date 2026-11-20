pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.application") version "8.11.1"
        id("org.jetbrains.kotlin.android") version "2.2.0"
        id("org.jetbrains.kotlin.jvm") version "2.2.0"
        id("org.jetbrains.kotlin.plugin.compose") version "2.2.0"
        id("org.jetbrains.kotlin.plugin.serialization") version "2.2.0"
        id("com.google.devtools.ksp") version "2.2.0-2.0.2"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "EngiLoopAI"

// The engine-independent core builds on any JVM. `-Pengiloop.coreOnly` skips the
// Android app for machines without the Android SDK (it still needs Google Maven).
include(":core")
if (!providers.gradleProperty("engiloop.coreOnly").isPresent) {
    include(":app")
}
