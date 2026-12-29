package dev.bishnoi.forgelog.core.support

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Reads a classpath resource; contract files come straight from data/contracts (see core/build.gradle.kts). */
object Resources {
    fun text(path: String): String {
        val stream = Resources::class.java.classLoader.getResourceAsStream(path)
            ?: error("Missing test resource: $path")
        return stream.use { String(it.readBytes(), Charsets.UTF_8) }
    }

    fun json(path: String): JsonElement = Json.parseToJsonElement(text(path))
}
