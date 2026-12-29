package dev.bishnoi.forgelog.mobile.sync

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PayloadCodecTest {
    private fun gzip(bytes: ByteArray) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    @Test
    fun `json survives a round trip, including non-ascii text`() {
        val json = """{"name":"Kniebeuge – Überkopf 🏋"}"""

        assertEquals(json, PayloadCodec.decode(PayloadCodec.encode(json)))
    }

    @Test
    fun `a large repetitive workout is much smaller on the wire`() {
        assertTrue(PayloadCodec.encode("x".repeat(200_000)).size < 2_000)
    }

    @Test
    fun `a payload that expands beyond the limit is refused`() {
        val bomb = gzip(ByteArray(5 * 1024 * 1024))

        assertTrue(bomb.size < 100_000)
        assertTrue(runCatching { PayloadCodec.decode(bomb) }.exceptionOrNull() is IOException)
    }

    @Test
    fun `a payload exactly at the limit is accepted and one byte more is not`() {
        val atLimit = gzip(ByteArray(1000) { 'a'.code.toByte() })

        assertEquals(1000, PayloadCodec.decode(atLimit, maxBytes = 1000).length)
        assertTrue(runCatching { PayloadCodec.decode(atLimit, maxBytes = 999) }.exceptionOrNull() is IOException)
    }

    @Test
    fun `bytes that are not gzip are an IOException`() {
        assertTrue(runCatching { PayloadCodec.decode("plain".toByteArray()) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { PayloadCodec.decode(ByteArray(0)) }.exceptionOrNull() is IOException)
    }

    @Test
    fun `a truncated stream is an IOException`() {
        val whole = PayloadCodec.encode("y".repeat(10_000))

        assertTrue(runCatching { PayloadCodec.decode(whole.copyOf(whole.size / 2)) }.exceptionOrNull() is IOException)
    }
}
