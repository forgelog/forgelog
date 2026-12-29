package dev.bishnoi.forgelog.mobile.support

import dev.bishnoi.forgelog.core.db.DatabaseConfig
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.mobile.AppServices
import java.io.File
import java.time.Clock
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource
import org.junit.rules.TemporaryFolder

/**
 * A fresh real database per test, seeded with the shipped exercise catalog. Provide [services] to
 * the screen through `LocalAppServices`; use [store] to arrange and inspect data.
 */
class AppServicesRule(private val clock: Clock = Clock.systemUTC()) : ExternalResource() {
    private val folder = TemporaryFolder()

    lateinit var store: MobileStore
        private set
    lateinit var services: AppServices
        private set

    override fun before() {
        folder.create()
        store = runBlocking {
            MobileStore.open(
                folder.root.resolve("test.db").path,
                DatabaseConfig(seedExercises = { catalog.bufferedReader() }, clock = clock),
            )
        }
        services = AppServices { store }
    }

    override fun after() {
        store.close()
        folder.delete()
    }

    private companion object {
        val catalog = File("../../mobile/src/db/exercises.seed.json")
    }
}
