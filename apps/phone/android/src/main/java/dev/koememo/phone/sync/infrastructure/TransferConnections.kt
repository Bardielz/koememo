package dev.koememo.phone.sync.infrastructure

import java.io.Closeable
import java.util.concurrent.Executor

/** Resources belong to one negotiation attempt. Cancellation must unblock its reader. */
internal class TransferConnections(private val closer: Executor, private val failed: (Exception) -> Unit) {
    private val streams = mutableListOf<Closeable>()
    private var closed = false

    // Called on the transfer thread, including when open/upgrade returns after cancellation.
    fun <T : Closeable> attach(stream: T): T {
        synchronized(this) {
            if (!closed) {
                streams.add(stream)
                return stream
            }
        }
        closeSafely(stream)
        throw java.io.IOException("Transfer already closed")
    }

    @Synchronized private fun detach(): List<Closeable> {
        closed = true
        return streams.reversed().also { streams.clear() }
    }

    fun cancel() {
        val owned = detach()
        if (owned.isNotEmpty()) closer.execute { owned.forEach(::closeSafely) }
    }

    fun finish() = detach().forEach(::closeSafely)

    private fun closeSafely(stream: Closeable) {
        try { stream.close() } catch (e: Exception) { failed(e) }
    }
}
