package dev.koememo.phone.playback.infrastructure

import dev.koememo.asr.streaming.PcmFormat
import dev.koememo.asr.streaming.PcmTranscriptStream
import dev.koememo.asr.streaming.withInputFormat
import dev.koememo.phone.sessions.domain.SessionClip

private val handoff = PcmHandoff()

/** Feed normalized mono samples on the same 16 kHz clock used for live microphone input. */
internal fun readRecordingPcm(clip: SessionClip, finished: () -> Boolean = { false }, resumeFrame16k: Long = 0,
                              onStartFrame: (Long) -> Unit = {}, share: Boolean = false,
                              consume: (FloatArray) -> Unit) {
    if (!share || resumeFrame16k != 0L) return decodePcm(clip, finished, resumeFrame16k, onStartFrame, consume)
    onStartFrame(0)
    handoff.read(clip.file.canonicalPath + "/" + clip.hash, finished,
        decode = { decodePcm(clip, finished, 0, {}, it) }, consume = consume)
}

private fun decodePcm(clip: SessionClip, finished: () -> Boolean, resumeFrame16k: Long,
                      onStartFrame: (Long) -> Unit, consume: (FloatArray) -> Unit) {
    val sink = object : PcmTranscriptStream {
        override fun accept(pcm: FloatArray) = consume(pcm)
        override fun finish() {}
        override fun reset() {}
        override fun close() {}
    }
    var input: PcmTranscriptStream? = null
    var sampleRate = 0
    try {
        RecordingDecoder.read(clip.file, clip.hash, 250, finished, resumeFrame16k, onStartFrame) { samples, rate, _ ->
            if (input == null) {
                sampleRate = rate
                input = sink.withInputFormat(PcmFormat(rate))
            }
            check(sampleRate == rate) { "音轨采样率发生变化" }
            input!!.accept(samples)
        }
        input?.finish()
    } finally { input?.close() }
}
