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
abstract class CheckPortableTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFiles: ConfigurableFileCollection

    @get:Input
    abstract val projectDirPath: Property<String>

    @TaskAction
    fun check() {
        val banned = listOf(
            Regex("""\b(java|javax|android|androidx)\.[a-z]"""),
            Regex("""\bkotlin\.jvm\."""),
            Regex("""@(Jvm[A-Za-z]*|Synchronized)\b"""),
            Regex("""\bsynchronized\b"""),
            Regex("""\.format\("""),
            Regex("""\b(System|Thread|Math|Character|Integer|Runtime)\."""),
            Regex("""\.javaClass\b|::class\.java\b"""),
        )
        val prefix = projectDirPath.get() + "/"
        val problems = mutableListOf<String>()
        sourceFiles.forEach { file ->
            // Blank out comments so prose can mention these names; keep line numbers.
            val text = file.readText().replace(Regex("""/\*[\s\S]*?\*/""")) { m -> "\n".repeat(m.value.count { it == '\n' }) }
            text.lines().forEachIndexed { index, line ->
                val code = line.substringBefore("//")
                if (banned.any { it.containsMatchIn(code) }) {
                    problems += "${file.absolutePath.removePrefix(prefix)}:${index + 1}: ${line.trim()}"
                }
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Not portable:\n" + problems.joinToString("\n"))
        }
    }
}

val checkPortable by tasks.registering(CheckPortableTask::class) {
    group = "verification"
    description = "Fails when main sources use JVM or Android only APIs."
    sourceFiles.from(fileTree("src/main") { include("**/*.kt") })
    projectDirPath.set(projectDir.absolutePath)
}
tasks.named("check") { dependsOn(checkPortable) }
tasks.named("test") { dependsOn(checkPortable) }
