package dev.watchmemory.bootstrap

import android.app.Application
import dev.watchmemory.transfer.infrastructure.AudioTransferSession
import dev.watchmemory.transfer.IncomingTransferHandler
import io.github.bardielz.fieldsignal.peer.PeerChannel

class WatchApplication : Application(), IncomingTransferHandler {
    private lateinit var graph: AppGraph

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph.get(this)
    }

    override fun serve(channel: PeerChannel) {
        AudioTransferSession(this, graph.settings.diagnosticsEnabled, graph.telemetry).serve(channel)
    }
}
