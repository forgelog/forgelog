package dev.bishnoi.forgelog.sync

/** Wire version this code writes and the highest `min_reader_version` it can read. */
const val PROTOCOL_VERSION = 3

enum class Writer(val wire: String) {
    PHONE("phone"),
    WATCH("watch"),
    ;

    val other: Writer get() = if (this == PHONE) WATCH else PHONE

    companion object {
        fun fromWire(value: String): Writer? = entries.firstOrNull { it.wire == value }
    }
}

/** When and by whom a value was last changed. Orders by ms, then by writer name. */
data class Stamp(val ms: Long, val writer: Writer) : Comparable<Stamp> {
    override fun compareTo(other: Stamp): Int {
        val byMs = ms.compareTo(other.ms)
        return if (byMs != 0) byMs else writer.wire.compareTo(other.writer.wire)
    }

    fun encode(): String = "$ms:${writer.wire}"

    companion object {
        /** Parses `"<ms>:<writer>"`; null when malformed or ms is negative. */
        fun parse(text: String): Stamp? {
            val parts = text.split(':')
            if (parts.size != 2) return null
            val ms = parts[0].toLongOrNull() ?: return null
            val writer = Writer.fromWire(parts[1]) ?: return null
            return if (ms < 0) null else Stamp(ms, writer)
        }
    }
}

data class Stamped<out T>(val value: T, val stamp: Stamp)
