package dev.watchmemory

import io.github.bardielz.fieldsignal.peer.PeerChannel
import io.github.bardielz.fieldsignal.peer.WearPeerListener

class AudioTransferService : WearPeerListener() {
    override fun onPeerOpened(channel: PeerChannel) = ArchiveTransferJob.enqueue(this, channel)
}
