package dev.koememo.phone.transcription.infrastructure.offline

import dev.koememo.asr.streaming.AsrText
import dev.koememo.asr.streaming.AsrUpdate
import dev.koememo.asr.streaming.AsrWord
import dev.koememo.asr.streaming.UtteranceStream
import dev.koememo.phone.playback.infrastructure.readRecordingPcm
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.transcription.domain.DistantSpeechEnhancer
import java.util.concurrent.CancellationException
import org.json.JSONObject

internal data class AcousticContext(val text: String, val samples: FloatArray, val enhanced: Boolean)

internal fun contiguousFiles(before: SessionClip, after: SessionClip): Boolean {
    val run = before.run ?: return false
    val a = before.span ?: return false
    val b = after.span ?: return false
    return run === after.run && !before.hashMismatch && !after.hashMismatch &&
        a.endUs == b.startUs && run.discontinuitiesUs().none { kotlin.math.abs(it - b.startUs) <= 1000 }
}

/** Keep only the audio needed for an overlap. Never persist PCM alongside the user's transcript. */
private class Tail {
    private val buffer = FloatArray(UtteranceStream.OVERLAP)
    private var count = 0
    fun append(pcm: FloatArray) {
        val added = minOf(buffer.size, pcm.size)
        val kept = minOf(count, buffer.size - added)
        buffer.copyInto(buffer, 0, count - kept, count)
        pcm.copyInto(buffer, kept, pcm.size - added)
        count = kept + added
    }
    fun last(n: Int) = buffer.copyOfRange(count - n, count)
    fun clear() { count = 0 }
}

private fun readConditioned(clip: SessionClip, enhanced: Boolean, cancelled: () -> Boolean,
                            gap: () -> Unit, resumeFrame: Long = 0, started: (Long) -> Unit = {}, share: Boolean = false,
                            consume: (FloatArray) -> Unit) {
    val span = clip.span
    val breaks = if (span == null) emptyList() else clip.run?.discontinuitiesUs().orEmpty()
        .filter { it > span.startUs && it < span.endUs }.map { (it - span.startUs) * 16 / 1000 }.distinct()
    var boundary = 0
    var frame = 0L
    fun enhancer() = if (enhanced) DistantSpeechEnhancer(UtteranceStream.RATE) else null
    var processor = enhancer()
    readRecordingPcm(clip, finished = { if (cancelled()) throw CancellationException() else false },
        share = share, resumeFrame16k = if (enhanced) 0 else resumeFrame, onStartFrame = { start ->
            frame = start
            boundary = breaks.indexOfFirst { it >= start }.let { if (it < 0) breaks.size else it }
            started(start)
        }) { pcm ->
        if (cancelled()) throw CancellationException()
        var offset = 0
        while (offset < pcm.size) {
            if (breaks.getOrNull(boundary) == frame) {
                gap()
                processor = enhancer()
                boundary++
            }
            val remaining = pcm.size - offset
            val n = minOf(remaining.toLong(), (breaks.getOrNull(boundary) ?: Long.MAX_VALUE) - frame).toInt()
            val block = if (n == pcm.size) pcm else pcm.copyOfRange(offset, offset + n)
            processor?.process(block)
            consume(block)
            frame += n
            offset += n
        }
    }
}

internal fun savedContext(clip: SessionClip, data: JSONObject, enhanced: Boolean, cancelled: () -> Boolean): AcousticContext? {
    val rows = data.getJSONArray("windows")
    val last = rows.optJSONObject(rows.length() - 1) ?: return null
    val carry = last.optInt("carry_frames")
    if (carry <= 0) return null
    val tail = Tail()
    // AAC perceptual noise synthesis has decoder state. Rebuild saved overlap exactly.
    readConditioned(clip, enhanced, cancelled, tail::clear, consume = tail::append)
    return AcousticContext(last.getString("text"), tail.last(carry), enhanced)
}

internal fun transcribeFile(clip: SessionClip, data: JSONObject, enhanced: Boolean, recognizer: PhoneRecognizer,
                            cancelled: () -> Boolean, prefix: AcousticContext?, share: Boolean = false, save: (AsrUpdate) -> Unit): AcousticContext? {
    val rows = data.getJSONArray("windows")
    val last = rows.optJSONObject(rows.length() - 1)
    val resume = last?.getLong("end_frame") ?: 0L
    val tail = Tail()
    var frame = 0L
    var stream: UtteranceStream? = null
    var lastGap = -1L
    fun open(): UtteranceStream {
        val context = when {
            frame == lastGap -> null
            frame == 0L -> prefix?.takeIf { it.enhanced == enhanced }
            frame == resume && last != null -> AcousticContext(last.getString("text"), tail.last(last.optInt("carry_frames")), enhanced)
            else -> null
        }
        return UtteranceStream({ samples, _ ->
            if (cancelled()) throw CancellationException()
            val text = recognizer.recognizeWindow(samples, UtteranceStream.RATE)
            AsrText(text.text, text.words.map { AsrWord(it.text, it.start, it.end) })
        }, save, drafts = false, previousText = context?.text.orEmpty(),
            leftContext = context?.samples ?: FloatArray(0), startSample = frame)
    }
    try {
        readConditioned(clip, enhanced, cancelled, {
            stream?.finish()
            stream?.close()
            stream = null
            tail.clear()
            lastGap = frame
        }, resumeFrame = if ((last?.optInt("carry_frames") ?: 0) == 0) (resume - 1).coerceAtLeast(0) else 0,
            share = share, started = { frame = it }) { pcm ->
            val skip = (resume - frame).coerceIn(0, pcm.size.toLong()).toInt()
            if (skip > 0) {
                tail.append(if (skip == pcm.size) pcm else pcm.copyOf(skip))
                frame += skip
            }
            if (skip < pcm.size) {
                val active = stream ?: open().also { stream = it }
                val fresh = if (skip == 0) pcm else pcm.copyOfRange(skip, pcm.size)
                active.accept(fresh)
                tail.append(fresh)
                frame += fresh.size
            }
        }
        check(frame > 0 && frame >= resume) { "音轨与转写断点不一致" }
        stream?.finishBoundary(true)
        val end = rows.optJSONObject(rows.length() - 1) ?: return null
        val carry = end.optInt("carry_frames")
        return if (carry > 0) AcousticContext(end.getString("text"), tail.last(carry), enhanced) else null
    } finally { stream?.close() }
}
