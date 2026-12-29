package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** In memory, no threads: for tests that run on virtual time. */
class FakeDataStore<T>(initial: T) : DataStore<T> {
    private val current = MutableStateFlow(initial)
    private val mutex = Mutex()
    override val data: Flow<T> = current

    override suspend fun updateData(transform: suspend (t: T) -> T): T = mutex.withLock {
        transform(current.value).also { current.value = it }
    }
}
