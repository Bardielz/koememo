package dev.watchmemory.transfer

import io.github.bardielz.fieldsignal.peer.PeerChannel
import io.github.bardielz.fieldsignal.peer.PeerStream
import java.io.IOException

/** Cancelling the scheduled transfer must also unblock a negotiated Wi-Fi stream. */
class ArchiveChannel(private val control: PeerChannel) : PeerChannel by control {
    private var route: PeerStream? = null
    private var closed = false

    @Synchronized fun attach(stream: PeerStream) {
        if (closed) {
            stream.close()
            throw IOException("Transfer already stopped")
        }
        route = stream
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        try { route?.close() } finally { control.close() }
    }
}
