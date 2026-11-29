package dev.koememo.phone.transcription.application

import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger

/** Count model owners until their recognizer is closed, including workers draining a checkpoint. */
internal object AsrLanes {
    private val permits = Semaphore(2, true)
    private val liveRequests = AtomicInteger()
    val offlineCapacity get() = (2 - liveRequests.get()).coerceAtLeast(0)
    @Volatile var changed: (() -> Unit)? = null

    fun <T> offline(block: () -> T): T {
        permits.acquire()
        try { return block() } finally { permits.release() }
    }
    fun <T> live(block: () -> T): T {
        liveRequests.incrementAndGet()
        try {
            changed?.invoke()
            return offline(block)
        } finally {
            liveRequests.decrementAndGet()
            changed?.invoke()
        }
    }
}
