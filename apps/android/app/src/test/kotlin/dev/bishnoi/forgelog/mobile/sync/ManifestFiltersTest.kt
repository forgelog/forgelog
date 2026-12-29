package dev.bishnoi.forgelog.mobile.sync

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The listener service is only woken for what it handles, and the paths match the contract. */
class ManifestFiltersTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test
    fun `data filters use the v3 watch paths with a prefix for workouts`() {
        assertTrue(manifest.contains("""android:pathPrefix="/forgelog/v3/workout/watch/""""))
        assertTrue(manifest.contains("""android:path="/forgelog/v3/acks/watch""""))
        assertTrue(manifest.contains("""android:path="/forgelog/v3/request-sync""""))
    }

    @Test
    fun `no protocol 2 paths remain`() {
        assertFalse(manifest.contains("workout-mailbox"))
        assertFalse(manifest.contains("\"/request-sync\""))
    }
}
