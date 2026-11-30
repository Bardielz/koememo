package dev.watchmemory.transfer

import io.github.bardielz.fieldsignal.peer.PeerChannel

const val P2P_CAPABILITY = "koememo_audio_p2p_v1"
const val P2P_CHANNEL = "/koememo/audio/v1/peer-v1"

interface IncomingTransferHandler {
    fun serve(channel: PeerChannel)
}
