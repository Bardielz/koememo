package dev.koememo.phone.playback.infrastructure

import android.media.*
import android.os.SystemClock
import dev.koememo.sync.sha256
import dev.watchmemory.recording.infrastructure.opus.OpusPackets
import java.io.File
import java.nio.ByteOrder

/** Decode one KoeMemo segment with bounded memory; timestamps use the saved media timeline. */
internal object RecordingDecoder {
    fun read(file: File, expectedHash: String, blockMs: Int = 15000, finished: () -> Boolean = { false },
             resumeFrame16k: Long = 0, onStartFrame: (Long) -> Unit = {},
             consume: (FloatArray, Int, Int) -> Unit) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            // Sync may atomically replace this path while a session is being transcribed.
            file.inputStream().use { source ->
                check(source.sha256() == expectedHash) { "音频已更换，请重试" }
                source.channel.position(0)
                extractor.setDataSource(source.fd)
            }
            extractor.selectTrack(0)
            val format = extractor.getTrackFormat(0)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            val landed = seekAacPreroll(extractor, format, file, resumeFrame16k)
            var discard = if (landed == null) 0L else resumeFrame16k - landed
            onStartFrame(if (landed == null) 0L else resumeFrame16k)
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val toc = ByteArray(2)
            var opusUs = 0L
            var inputEnded = false
            var window = FloatArray(rate * blockMs / 1000)
            var count = 0
            var lastProgress = SystemClock.elapsedRealtime()
            while (!Thread.currentThread().isInterrupted) {
                if (finished()) return
                check(SystemClock.elapsedRealtime() - lastProgress < 30000) { "音频解码超时" }
                if (!inputEnded) {
                    val slot = codec.dequeueInputBuffer(10000)
                    if (slot >= 0) {
                        val input = checkNotNull(codec.getInputBuffer(slot))
                        input.clear()
                        val size = extractor.readSampleData(input, 0)
                        inputEnded = size < 0
                        val pts = if (mime == "audio/opus") opusUs else extractor.sampleTime.coerceAtLeast(0)
                        if (!inputEnded) {
                            if (mime == "audio/opus") {
                                val n = minOf(2, size)
                                for (i in 0 until n) toc[i] = input.get(i)
                                opusUs += OpusPackets.samples(toc, n) * 1000000L / 48000
                            }
                            extractor.advance()
                        }
                        codec.queueInputBuffer(slot, 0, size.coerceAtLeast(0), pts,
                            if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        lastProgress = SystemClock.elapsedRealtime()
                    }
                }
                val slot = codec.dequeueOutputBuffer(info, 10000)
                if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val decoded = codec.outputFormat
                    channels = decoded.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    check(channels in 1..32)
                    check(decoded.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_16BIT)
                    rate = decoded.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    check(count == 0 && rate in 8000..96000)
                    window = FloatArray(rate * blockMs / 1000)
                } else if (slot >= 0) {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val data = checkNotNull(codec.getOutputBuffer(slot)).order(ByteOrder.LITTLE_ENDIAN)
                            data.position(info.offset); data.limit(info.offset + info.size)
                            val shorts = data.asShortBuffer()
                            check(shorts.remaining() % channels == 0)
                            if (discard > 0) {
                                check(rate == 16000)
                                val skip = minOf(discard, (shorts.remaining() / channels).toLong()).toInt()
                                shorts.position(shorts.position() + skip * channels)
                                discard -= skip
                            }
                            while (shorts.hasRemaining()) {
                                var sum = 0
                                repeat(channels) { sum += shorts.get().toInt() }
                                window[count++] = sum / (32768f * channels)
                                if (count == window.size) {
                                    consume(window, rate, count)
                                    count = 0
                                }
                            }
                        }
                    } finally { codec.releaseOutputBuffer(slot, false) }
                    lastProgress = SystemClock.elapsedRealtime()
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        if (count > 0) consume(window.copyOf(count), rate, count)
                        return
                    }
                }
            }
            throw InterruptedException()
        } finally { try { decoder?.release() } finally { extractor.release() } }
    }

    /** Raw 16 kHz AAC-LC has 1024 samples per access unit and no container edit list.
     * Only trust a seek which lands on that clock, with at least a second of decoder preroll. */
    private fun seekAacPreroll(extractor: MediaExtractor, format: MediaFormat, file: File, resume: Long): Long? {
        if (resume <= 16_000 || !file.extension.equals("aac", true) ||
            format.getString(MediaFormat.KEY_MIME) != MediaFormat.MIMETYPE_AUDIO_AAC ||
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE) != 16000) return null
        val config = format.getByteBuffer("csd-0")?.duplicate() ?: return null
        if (config.remaining() < 2 || (config.get().toInt() and 255) ushr 3 != 2 ||
            (config.get().toInt() and 4) != 0) return null
        val originUs = extractor.sampleTime
        if (originUs < 0) return null
        val targetUs = originUs + (resume - 16_000) * 1_000_000 / 16_000
        extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val landedUs = extractor.sampleTime
        if (landedUs == originUs) return null
        val elapsed = landedUs - originUs
        if (landedUs in (originUs + 1)..targetUs && elapsed % 64_000L == 0L) {
            return elapsed / 64_000L * 1024
        }
        extractor.seekTo(originUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        check(extractor.sampleTime == originUs) { "无法恢复音轨起点" }
        return null
    }
}
