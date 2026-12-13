package dev.koememo.phone.transcription.infrastructure

import dev.koememo.phone.transcription.infrastructure.offline.IdleRecognizerCache
import java.util.concurrent.CancellationException

/** An idle model belongs to no Activity, job or cancellation token. */
internal class WarmModel<T : AutoCloseable>(timeoutMs: Long) {
    private class Slot<T : AutoCloseable>(val key: String) {
        @Volatile var cancelled: (() -> Boolean)? = null
        fun close() { value?.close() }
        var value: T? = null
    }
    private val idle = IdleRecognizerCache<Slot<T>>(timeoutMs) { it.close() }
    fun clear() { idle.take()?.close() }
    fun trim() { idle.disposeAsync() }

    inner class Lease(private val key: String, private val stopped: () -> Boolean,
                      private val create: (() -> Boolean) -> T) : AutoCloseable {
        private var current: Slot<T>? = null
        private var busy = false
        private var closed = false
        private var failed = false
        val model get() = synchronized(this) { current?.value }

        fun <R> useModel(call: (T, Boolean) -> R): R {
            synchronized(this) {
                if (closed || stopped()) throw CancellationException()
                check(!busy && !failed)
                busy = true
            }
            var success = false
            try {
                var reused = false
                val slot = synchronized(this) { current } ?: run {
                    val previous = idle.take()
                    if (previous != null && previous.key != key) previous.close()
                    val entry = previous?.takeIf { it.key == key } ?: Slot<T>(key)
                    reused = entry.value != null
                    entry.cancelled = stopped
                    if (!reused) {
                        val engine = create { entry.cancelled?.invoke() ?: true }
                        entry.value = engine
                    }
                    synchronized(this) {
                        if (closed || stopped()) {
                            entry.cancelled = null
                            entry.close()
                            throw CancellationException()
                        }
                        current = entry
                    }
                    entry
                }
                return call(requireNotNull(slot.value), reused).also { success = true }
            } finally {
                synchronized(this) {
                    busy = false
                    if (!success) failed = true
                }
            }
        }

        override fun close() {
            val (slot, discard) = synchronized(this) {
                closed = true
                val owned = current ?: return
                current = null
                owned.cancelled = null
                owned to (busy || failed || stopped())
            }
            if (discard) slot.close() else idle.put(slot)
        }
    }
}
