// Locks the build tools themselves (the Android and Kotlin plugins and what they depend on).
buildscript {
    dependencyLocking {
        lockAllConfigurations()
        lockFile = file("gradle.lockfile")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// After changing a dependency, refresh the lock files with:
// ./gradlew buildEnvironment :core:dependencies :app:dependencies :sync:dependencies --write-locks
dependencyLocking {
    lockAllConfigurations()
}

subprojects {
    dependencyLocking {
        lockAllConfigurations()
    }
}
