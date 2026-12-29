package dev.bishnoi.forgelog.core.db

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Port of db/__tests__/id.test.ts (the two generator sources become explicit parameters). */
class IdTest {
    @Test
    fun `uses the native secure UUID generator`() {
        var calls = 0
        val value = secureUuid({ calls++; "123e4567-e89b-42d3-a456-426614174000" }, { error("not used") })
        assertEquals("123e4567-e89b-42d3-a456-426614174000", value)
        assertEquals(1, calls)
    }

    @Test
    fun `falls back to the web crypto UUID generator`() {
        assertEquals("987e6543-e21b-42d3-a456-426614174999", secureUuid({ "" }, { "987e6543-e21b-42d3-a456-426614174999" }))
    }

    @Test
    fun `falls back when the native generator is unavailable`() {
        assertEquals("987e6543-e21b-42d3-a456-426614174111", secureUuid(null, { "987e6543-e21b-42d3-a456-426614174111" }))
    }

    @Test
    fun `throws when secure UUID generation is unavailable`() {
        val error = assertFailsWith<IllegalStateException> { secureUuid({ "" }, null) }
        assertEquals("Secure UUID generation is unavailable", error.message)
    }

    @Test
    fun `default generator yields distinct UUIDs`() {
        val a = id()
        val b = id()
        assertTrue(a != b && Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(a))
    }
}
