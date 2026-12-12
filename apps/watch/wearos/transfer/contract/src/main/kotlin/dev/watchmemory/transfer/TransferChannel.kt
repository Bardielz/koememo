package dev.watchmemory.transfer

import io.github.bardielz.fieldsignal.peer.PeerChannel

const val P2P_CAPABILITY = "koememo_audio_p2p_v1"
const val P2P_CHANNEL = "/koememo/audio/v1/peer-v1"
const val P2P_ROUTED_CAPABILITY = "koememo_audio_p2p_v2"
const val P2P_ROUTED_CHANNEL = "/koememo/audio/v1/peer-v2"
const val P2P_DELTA_CAPABILITY = "koememo_audio_p2p_v3"
const val P2P_DELTA_CHANNEL = "/koememo/audio/v1/peer-v3"

interface IncomingTransferHandler {
    fun serve(channel: PeerChannel)
}
