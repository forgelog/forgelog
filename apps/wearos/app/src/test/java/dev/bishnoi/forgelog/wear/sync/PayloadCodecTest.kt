package dev.bishnoi.forgelog.wear.sync

import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PayloadCodecTest {
    @Test
    fun `json round trips through gzip as utf-8`() {
        val json = """{"name":"Beinpresse – 100 kg","emoji":"💪"}"""

        assertEquals(json, PayloadCodec.decode(PayloadCodec.encode(json)))
    }

    @Test
    fun `the payload is real gzip, which the phone reads too`() {
        val bytes = PayloadCodec.encode("{}")

        assertArrayEquals(byteArrayOf(0x1f, 0x8b.toByte()), bytes.copyOf(2))
        assertEquals("payload_gz", PayloadCodec.KEY)
    }

    @Test
    fun `anything that is not gzip is refused`() {
        assertThrows(IOException::class.java) { PayloadCodec.decode("{}".toByteArray()) }
        assertThrows(IOException::class.java) { PayloadCodec.decode(ByteArray(0)) }
    }

    @Test
    fun `a payload that unpacks to more than the cap is refused`() {
        val bomb = PayloadCodec.encode("a".repeat(PayloadCodec.MAX_DECODED_BYTES + 1))
        val atCap = PayloadCodec.encode("a".repeat(PayloadCodec.MAX_DECODED_BYTES))

        assertThrows(IOException::class.java) { PayloadCodec.decode(bomb) }
        assertEquals(PayloadCodec.MAX_DECODED_BYTES, PayloadCodec.decode(atCap).length)
    }
}
