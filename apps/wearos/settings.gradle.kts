pluginManagement {
    repositories {
        google()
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

rootProject.name = "forgelog-wearos"
include(":app")

// Shared phone/watch sync logic: plain Kotlin, built by both apps.
include(":sync")
project(":sync").projectDir = file("../../shared/sync")
