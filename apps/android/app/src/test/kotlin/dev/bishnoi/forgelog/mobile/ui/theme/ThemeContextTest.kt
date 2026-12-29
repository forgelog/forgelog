package dev.bishnoi.forgelog.mobile.ui.theme

import org.junit.Test
import org.junit.Assert.assertSame

class ThemeContextTest {
    @Test
    fun `system mode follows a dark OS scheme`() {
        assertSame(DarkColors, resolveColors(ThemeMode.System, true))
    }

    @Test
    fun `system mode follows a light OS scheme`() {
        assertSame(LightColors, resolveColors(ThemeMode.System, false))
    }

    @Test
    fun `system mode falls back to light when OS scheme is unknown`() {
        assertSame(LightColors, resolveColors(ThemeMode.System, null))
    }

    @Test
    fun `light mode ignores the OS scheme`() {
        assertSame(LightColors, resolveColors(ThemeMode.Light, true))
    }

    @Test
    fun `dark mode ignores the OS scheme`() {
        assertSame(DarkColors, resolveColors(ThemeMode.Dark, false))
    }
}
