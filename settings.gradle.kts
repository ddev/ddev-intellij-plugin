pluginManagement {
    repositories {
        // Prefer Google's official Maven Central mirror for plugin transitive dependencies so
        // gradlePluginPortal() redirects do not hit Maven Central HTTP 429 limits on CI.
        maven("https://maven-central.storage-download.googleapis.com/maven2") {
            name = "MavenCentralMirror"
        }
        gradlePluginPortal()
    }
}

plugins {
    // Auto-provisions the Java toolchain declared in build.gradle.kts
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "ddev-intellij-plugin"
