package dev.bishnoi.forgelog.wear.logic

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncLabelsTest {
    private val minute = 60_000L

    @Test
    fun `last synced is relative and compact`() {
        val now = 10_000_000L
        assertEquals("Routines synced just now", lastSyncedLabel(now, now - 30_000))
        assertEquals("Routines synced 1 min ago", lastSyncedLabel(now, now - minute))
        assertEquals("Routines synced 59 min ago", lastSyncedLabel(now, now - 59 * minute))
        assertEquals("Routines synced 3 h ago", lastSyncedLabel(now, now - 3 * 60 * minute))
        assertEquals("Routines synced 2 d ago", lastSyncedLabel(now * 100, now * 100 - 2 * 24 * 60 * minute))
    }

    @Test
    fun `a time in the future counts as just now`() {
        assertEquals("Routines synced just now", lastSyncedLabel(1_000, 5_000))
    }

    @Test
    fun `waiting workouts are counted`() {
        assertEquals("1 workout waiting for phone", waitingForPhoneLabel(1))
        assertEquals("3 workouts waiting for phone", waitingForPhoneLabel(3))
    }
}
