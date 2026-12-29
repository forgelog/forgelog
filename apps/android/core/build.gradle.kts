plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

// Pure Kotlin/JVM module: no Android imports. It also runs on Android (minSdk 24 with
// core library desugaring), so avoid JVM APIs that are unavailable there.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// Contract fixtures and the sync schema live in data/contracts and are shared with the
// Wear OS suite; reference them in place, never copy them.
sourceSets {
    test {
        resources.srcDir(rootProject.file("../../data/contracts"))
    }
}

// The routine-template test checks template exercises against the seeded catalog. Pull just
// that one file into the test classpath at build time (no checked-in copy).
tasks.processTestResources {
    from(rootProject.file("app/src/main/assets")) {
        include("exercises.seed.json")
    }
}

dependencies {
    // The shared phone/watch sync records, merge rules and engine.
    api(project(":sync"))
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.core)
    api(libs.androidx.sqlite)
    // BundledSQLiteDriver: ships its own SQLite, so behaviour is identical on the JVM (tests,
    // benchmarks) and on Android, and does not depend on the OS SQLite version.
    implementation(libs.androidx.sqlite.bundled)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
