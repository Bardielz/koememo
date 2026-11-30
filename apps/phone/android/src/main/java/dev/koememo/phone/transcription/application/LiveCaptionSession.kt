package dev.koememo.phone.transcription.application

import dev.koememo.phone.transcription.domain.CaptionStatus
import dev.koememo.phone.transcription.domain.LiveCaption
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.asr.streaming.PcmFormat
import dev.koememo.asr.streaming.withInputFormat
import dev.koememo.asr.streaming.AsrUpdate
import dev.koememo.asr.streaming.PcmTranscriptStream
import java.util.concurrent.ArrayBlockingQueue

internal class LiveCaptionSession(
    private val open: ((AsrUpdate) -> Unit) -> PcmTranscriptStream,
    private val append: (LiveLine) -> Unit,
    private val publish: (LiveCaption) -> Unit,
    private val reportFailure: (Throwable) -> Unit,
    private val input: PcmFormat = PcmFormat(RATE),
) : AutoCloseable {
    companion object { const val RATE = 16000 }
    private class Block(var bytes: ByteArray) {
        var start = 0L
        var count = 0
    }
    private val queue = ArrayBlockingQueue<Block>(65) // One slot reserved for the stop signal.
    private val reusable = ArrayBlockingQueue<Block>(64)
    private val end = Block(ByteArray(0))
    @Volatile private var ending = false
    @Volatile private var failed = false
    private var produced = 0L // Only the capture thread writes this; ending publishes its final value.
    // Decoder thread owns this boundary until close joins it. A draft has no saved text yet.
    private var finalizedThrough = 0L
    // Bound the live reading window. The journal retains the entire recording.
    private var recent = emptyList<LiveLine>()
    private val worker = Thread({ AsrLanes.live { recognize() } }, "KoeMemoLiveASR").apply { start() }

    /** Called on the capture thread. The recorder reuses its source buffer. */
    fun offer(bytes: ByteArray, count: Int) {
        if (ending || count <= 0) return
        val start = produced
        produced += count / (2 * input.channels)
        if (failed || queue.remainingCapacity() <= 1) return
        val block = reusable.poll() ?: Block(ByteArray(count))
        if (block.bytes.size < count) block.bytes = ByteArray(count)
        bytes.copyInto(block.bytes, endIndex = count)
        block.start = start
        block.count = count
        queue.offer(block)
    }

    private fun save(kind: String, start: Long, end: Long, text: String = "", notice: CaptionStatus? = null) {
        val line = LiveLine(kind, start, end, text)
        append(line)
        if (kind == "gap") finalizedThrough = end
        recent = recent.takeLast(39) + line
        publish(LiveCaption(recent, notice = notice))
    }

    private fun recognize() {
        var consumed = 0L
        try {
            publish(LiveCaption(notice = CaptionStatus.LOADING))
            var base = 0L
            open { update ->
                if (update.isFinal && update.text.isNotBlank())
                    save("sentence", base + update.startSample, base + update.endSample, update.text)
                else publish(LiveCaption(recent, update.text))
                if (update.isFinal) finalizedThrough = base + update.endSample
            }.withInputFormat(input).use { decoder ->
                var scratch = FloatArray(0)
                publish(LiveCaption(notice = CaptionStatus.LISTENING))
                while (true) {
                    val block = queue.take()
                    if (block === end) break
                    if (block.start > consumed) {
                        decoder.finish()
                        save("gap", input.captionSamples(consumed), input.captionSamples(block.start))
                        decoder.reset()
                        base = input.captionSamples(block.start)
                    }
                    val samples = block.count / 2
                    val endFrame = block.start + samples / input.channels
                    if (scratch.size != samples) scratch = FloatArray(samples)
                    for (i in scratch.indices) {
                        val low = block.bytes[2 * i].toInt() and 255
                        val high = block.bytes[2 * i + 1].toInt() shl 8
                        scratch[i] = (low or high).toShort() / 32768f
                    }
                    // Only the copied floats are used beyond this point.
                    reusable.offer(block)
                    decoder.accept(scratch)
                    consumed = endFrame
                }
                decoder.finish()
                if (produced > consumed) save("gap", input.captionSamples(consumed), input.captionSamples(produced))
                if (recent.isEmpty()) publish(LiveCaption(notice = CaptionStatus.EMPTY))
            }
        } catch (e: Exception) {
            failure(input.captionSamples(consumed), e)
        } catch (e: LinkageError) {
            failure(input.captionSamples(consumed), e)
        }
    }
    private fun failure(at: Long, error: Throwable) {
        failed = true
        reportFailure(error)
        runCatching { save("error", at, at) }
        publish(LiveCaption(notice = CaptionStatus.FAILED))
    }
    @Synchronized override fun close() {
        if (!ending) {
            ending = true
            queue.offer(end)
        }
        worker.join()
        val endSample = input.captionSamples(produced)
        if (failed && endSample > finalizedThrough) {
            runCatching { save("gap", finalizedThrough, endSample, notice = CaptionStatus.FAILED) }
                .onFailure(reportFailure)
        }
    }
}
