package dev.bishnoi.forgelog.core.db

import java.util.UUID

/** Source of new row ids. */
fun interface IdGenerator {
    fun next(): String
}

/**
 * Port of `id()`: prefer the primary secure UUID source, fall back to the secondary one when the
 * primary is unavailable or yields an empty value, and fail loudly when neither works.
 */
fun secureUuid(primary: (() -> String?)?, fallback: (() -> String?)?): String {
    val primaryId = primary?.invoke()
    if (!primaryId.isNullOrEmpty()) return primaryId

    val fallbackId = fallback?.invoke()
    if (!fallbackId.isNullOrEmpty()) return fallbackId

    throw IllegalStateException("Secure UUID generation is unavailable")
}

/** Default generator: random (version 4) UUIDs from the JDK's `SecureRandom`. */
val DefaultIdGenerator: IdGenerator = IdGenerator { secureUuid({ UUID.randomUUID().toString() }, null) }

/** Generates a new id with the default generator. */
fun id(): String = DefaultIdGenerator.next()
