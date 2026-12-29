package dev.bishnoi.forgelog.wear.sync

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Every Data Layer item carries its JSON as UTF-8, gzipped, in one byte array (the phone does the same). */
object PayloadCodec {
    const val KEY = "payload_gz"
    const val MAX_DECODED_BYTES = 4 * 1024 * 1024

    fun encode(json: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(json.toByteArray(Charsets.UTF_8)) }
        return bytes.toByteArray()
    }

    /** Throws IOException for anything that is not gzip, or that unpacks to more than [MAX_DECODED_BYTES]. */
    fun decode(payload: ByteArray): String {
        val out = ByteArrayOutputStream()
        GZIPInputStream(payload.inputStream()).use { input ->
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > MAX_DECODED_BYTES) throw IOException("Payload is larger than $MAX_DECODED_BYTES bytes")
                out.write(buffer, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
