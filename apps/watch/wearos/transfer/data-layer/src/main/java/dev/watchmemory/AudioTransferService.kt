package dev.watchmemory

import dev.watchmemory.transfer.IncomingTransferHandler
import io.github.bardielz.fieldsignal.peer.PeerChannel
import io.github.bardielz.fieldsignal.peer.WearPeerListener

class AudioTransferService : WearPeerListener() {
    override fun onPeerOpened(channel: PeerChannel) = ArchiveTransferJob.enqueue(this, channel)
}

/** Archive sync can occupy its listener for minutes. Give live requests a separate listener. */
class LiveTransferService : WearPeerListener() {
    override fun onPeerOpened(channel: PeerChannel) = (application as IncomingTransferHandler).serve(channel)
}
