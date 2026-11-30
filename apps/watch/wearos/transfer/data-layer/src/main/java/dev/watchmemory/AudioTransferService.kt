package dev.watchmemory

import dev.watchmemory.transfer.IncomingTransferHandler
import io.github.bardielz.fieldsignal.peer.PeerChannel
import io.github.bardielz.fieldsignal.peer.WearPeerListener

class AudioTransferService : WearPeerListener() {
    override fun onPeerOpened(channel: PeerChannel) = (application as IncomingTransferHandler).serve(channel)
}
