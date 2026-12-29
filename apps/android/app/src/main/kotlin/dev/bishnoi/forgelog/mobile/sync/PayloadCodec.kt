package dev.bishnoi.forgelog.mobile.sync

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Data items carry gzip of the UTF-8 JSON under [KEY], so a long workout stays under the item size limit. */
internal object PayloadCodec {
    const val KEY = "payload_gz"

    /** What a payload may expand to; a bigger one is refused rather than held in memory. */
    const val MAX_JSON_BYTES = 4 * 1024 * 1024

    fun encode(json: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(json.toByteArray(Charsets.UTF_8)) }
        return out.toByteArray()
    }

    /** Throws [IOException] for bytes that are not gzip or that expand beyond [maxBytes]. */
    fun decode(bytes: ByteArray, maxBytes: Int = MAX_JSON_BYTES): String {
        val out = ByteArrayOutputStream()
        try {
            GZIPInputStream(bytes.inputStream()).use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (out.size() + read > maxBytes) throw IOException("payload is larger than $maxBytes bytes")
                    out.write(buffer, 0, read)
                }
            }
        } catch (e: java.util.zip.ZipException) {
            throw IOException("payload is not gzip", e)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
