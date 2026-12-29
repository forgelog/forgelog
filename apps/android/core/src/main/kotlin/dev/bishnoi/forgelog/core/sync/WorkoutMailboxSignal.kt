package dev.bishnoi.forgelog.core.sync

import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicReference

/**
 * Process-local signals between the application layer and the watch transport: "local state
 * changed, publish it" (one registered publisher) and "a peer mailbox was applied" (any number of
 * listeners). Instance-scoped so tests and the app each own theirs.
 */
class WorkoutMailboxSignal {
    private val publisher = AtomicReference<(() -> Unit)?>(null)
    private val appliedListeners = CopyOnWriteArraySet<() -> Unit>()

    fun registerPublisher(publish: () -> Unit) {
        publisher.set(publish)
    }

    fun signalPublisher() {
        publisher.get()?.invoke()
    }

    /** Returns a function that removes the listener again. */
    fun subscribeApplied(listener: () -> Unit): () -> Unit {
        appliedListeners.add(listener)
        return { appliedListeners.remove(listener) }
    }

    fun notifyApplied() {
        for (listener in appliedListeners) listener()
    }
}
