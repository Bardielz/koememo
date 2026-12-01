package dev.watchmemory

import dev.watchmemory.transfer.IncomingTransferHandler
import io.github.bardielz.fieldsignal.peer.PeerChannel
import io.github.bardielz.fieldsignal.peer.WearPeerListener

open class AudioTransferService : WearPeerListener() {
    override fun onPeerOpened(channel: PeerChannel) = (application as IncomingTransferHandler).serve(channel)
}

/** Archive sync can occupy its listener for minutes. Give live requests a separate listener. */
class LiveTransferService : AudioTransferService()
