package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.support.Resources
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Port of apps/mobile/src/sync/__tests__/contractSchema.test.ts (Ajv replaced by [ContractShapes]). */
class WorkoutMailboxContractTest {
    private fun fixture(name: String) = Resources.json("fixtures/$name")

    @Test
    fun `workout-mailbox fixture validates against the WorkoutMailbox schema`() {
        assertTrue(ContractShapes.isValidWorkoutMailbox(fixture("workout-mailbox.json")))
    }

    @Test
    fun `malformed and version-skew workout mailboxes fail schema validation`() {
        assertFalse(ContractShapes.isValidWorkoutMailbox(fixture("malformed-workout-mailbox.json")))
        assertFalse(ContractShapes.isValidWorkoutMailbox(fixture("version-skew-workout-mailbox.json")))
    }

    @Test
    fun `sync-snapshot fixture validates against the SyncSnapshot schema`() {
        assertTrue(ContractShapes.isValidSyncSnapshot(fixture("sync-snapshot.json")))
    }

    @Test
    fun `malformed-sync-snapshot fixture fails the SyncSnapshot schema`() {
        assertFalse(ContractShapes.isValidSyncSnapshot(fixture("malformed-sync-snapshot.json")))
    }

    @Test
    fun `version-skew-sync-snapshot fixture fails the SyncSnapshot schema`() {
        assertFalse(ContractShapes.isValidSyncSnapshot(fixture("version-skew-sync-snapshot.json")))
    }
}
