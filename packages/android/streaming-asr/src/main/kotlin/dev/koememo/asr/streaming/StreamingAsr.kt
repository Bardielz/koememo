package dev.koememo.asr.streaming

import java.io.Closeable

/** Sample offsets on the 16 kHz caption clock. A partial replaces the preceding partial. */
data class AsrUpdate(val startSample: Long, val endSample: Long, val text: String, val isFinal: Boolean)

/** Single-worker API. Feed normalized, interleaved PCM in the format supplied at open, off the capture thread. */
interface PcmTranscriptStream : Closeable {
    fun accept(pcm: FloatArray)
    fun finish()
    /** Discard the current utterance and reset sample offsets to zero after an input gap. */
    fun reset()
}

/** Re-decode only the current utterance, keeping both GGUF weights resident across revisions. */
internal class RevisingStream(
    private val decode: (FloatArray, (String) -> Unit) -> String,
    private val emit: (AsrUpdate) -> Unit,
    private val release: () -> Unit,
) : PcmTranscriptStream {
    private val rate = 16_000
    private val frame = rate / 50
    private val audio = FloatArray(8 * rate)
    private var used = 0
    private var cursor = 0L
    private var voiced = false
    private var quiet = 0
    private var nextDraft = rate * 2
    private var decoded = -1
    private var hypothesis = ""
    private var finished = false
    private var closed = false

    override fun accept(pcm: FloatArray) {
        check(!finished && !closed)
        var offset = 0
        while (offset < pcm.size) {
            val count = minOf(frame - used % frame, pcm.size - offset)
            pcm.copyInto(audio, used, offset, offset + count)
            used += count
            offset += count
            cursor += count
            if (used % frame != 0) continue
            measure(used - frame)
            when {
                voiced && (quiet >= rate * 7 / 10 || used == audio.size) -> commit()
                !voiced && used >= rate / 2 -> {
                    // Keep 200 ms of pre-roll while waiting for speech.
                    audio.copyInto(audio, 0, used - rate / 5, used)
                    used = rate / 5
                }
                voiced && used >= nextDraft -> recognize(false)
            }
        }
    }

    private fun measure(from: Int) {
        var energy = 0.0
        for (i in from until used) energy += audio[i] * audio[i]
        if (energy > (used - from) * 0.00001) {
            voiced = true
            quiet = 0
        } else quiet += used - from
    }

    private fun recognize(final: Boolean) {
        val started = System.nanoTime()
        if (decoded != used) {
            val result = decode(audio.copyOf(used)) { preview ->
                // On a revision retain the visible line until a token adds or changes text.
                if (!hypothesis.startsWith(preview)) publishDraft(preview)
            }
            if (final) hypothesis = result else publishDraft(result)
            decoded = used
        }
        if (final) emit(AsrUpdate(cursor - used, cursor, hypothesis, true))
        val elapsedSamples = (System.nanoTime() - started) / 1_000_000 * rate / 1000
        nextDraft = used + (elapsedSamples * 2).coerceIn(rate.toLong(), rate * 4L).toInt()
    }

    private fun publishDraft(text: String) {
        if (text == hypothesis) return
        hypothesis = text
        emit(AsrUpdate(cursor - used, cursor, text, false))
    }

    private fun commit() {
        if (voiced) recognize(true)
        clearUtterance()
    }

    private fun clearUtterance() {
        used = 0
        quiet = 0
        voiced = false
        decoded = -1
        hypothesis = ""
        nextDraft = rate * 2
    }

    override fun finish() {
        check(!closed)
        if (finished) return
        val tail = used % frame
        if (tail > 0) measure(used - tail)
        commit()
        finished = true
    }

    override fun reset() {
        check(!closed)
        clearUtterance()
        cursor = 0L
        finished = false
    }

    override fun close() {
        if (!closed) {
            closed = true
            release()
        }
    }
}
