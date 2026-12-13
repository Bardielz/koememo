package dev.koememo.phone.transcription.infrastructure.offline

import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Only idle recognizers enter the cache. Two concurrent jobs never share a native engine. */
internal class IdleRecognizerCache<T : Any>(private val timeoutMs: Long, private val release: (T) -> Unit) {
    private val executor = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "ASR idle release").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }

    private class Entry<T>(val engine: T) {
        var timeout: ScheduledFuture<*>? = null
    }
    private var idle: Entry<T>? = null

    @Synchronized fun take(): T? {
        val entry = idle ?: return null
        idle = null
        entry.timeout?.cancel(false)
        return entry.engine
    }

    fun disposeAsync() {
        val entry = take() ?: return
        executor.execute { release(entry) }
    }

    fun put(engine: T) {
        val previous = synchronized(this) {
            val displaced = take()
            val entry = Entry(engine)
            idle = entry
            entry.timeout = executor.schedule({ expire(entry) }, timeoutMs, TimeUnit.MILLISECONDS)
            displaced
        }
        previous?.let(release)
    }

    private fun expire(entry: Entry<T>) {
        synchronized(this) {
            if (idle !== entry) return
            idle = null
        }
        release(entry.engine)
    }
}
