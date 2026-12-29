package dev.bishnoi.forgelog.wear.sync

import com.google.android.gms.tasks.Tasks
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskAwaitTest {
    @Test
    fun `returns the result`() = runBlocking {
        assertEquals("ok", Tasks.forResult("ok").await())
    }

    @Test
    fun `a cancelled call is an ordinary failure, not a coroutine cancellation`() = runBlocking {
        val error = runCatching { Tasks.forCanceled<String>().await() }.exceptionOrNull()
        assertTrue("was $error", error is IOException)
    }
}
