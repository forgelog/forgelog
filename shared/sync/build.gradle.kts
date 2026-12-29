plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

// Included by both apps (apps/android and apps/wearos) as project ":sync". Each including build
// gets its own build directory so the two never overwrite each other.
layout.buildDirectory.set(file("build/${rootProject.name}"))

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

// Fixtures and the schema live in data/contracts and are shared with both apps' suites.
sourceSets {
    test {
        resources.srcDir(file("../../data/contracts"))
    }
}

dependencies {
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.networknt.json.schema.validator)
}

// Keeps the module portable (it should be able to become Kotlin Multiplatform): main sources may
// use only the Kotlin standard library, kotlinx.serialization and kotlinx.coroutines.
val mainSources = fileTree("src/main") { include("**/*.kt") }
val projectDirPath = projectDir.absolutePath
val checkPortable by tasks.registering {
    group = "verification"
    description = "Fails when main sources use JVM or Android only APIs."
    inputs.files(mainSources)
    doLast {
        val banned = listOf(
            Regex("""\b(java|javax|android|androidx)\.[a-z]"""),
            Regex("""\bkotlin\.jvm\."""),
            Regex("""@(Jvm[A-Za-z]*|Synchronized)\b"""),
            Regex("""\bsynchronized\b"""),
            Regex("""\.format\("""),
            Regex("""\b(System|Thread|Math|Character|Integer|Runtime)\."""),
            Regex("""\.javaClass\b|::class\.java\b"""),
        )
        val problems = mutableListOf<String>()
        mainSources.forEach { file ->
            // Blank out comments so prose can mention these names; keep line numbers.
            val text = file.readText().replace(Regex("""/\*[\s\S]*?\*/""")) { m -> "\n".repeat(m.value.count { it == '\n' }) }
            text.lines().forEachIndexed { index, line ->
                val code = line.substringBefore("//")
                if (banned.any { it.containsMatchIn(code) }) {
                    problems += "${file.absolutePath.removePrefix(projectDirPath + "/")}:${index + 1}: ${line.trim()}"
                }
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Not portable:\n" + problems.joinToString("\n"))
        }
    }
}
tasks.named("check") { dependsOn(checkPortable) }
tasks.named("test") { dependsOn(checkPortable) }
