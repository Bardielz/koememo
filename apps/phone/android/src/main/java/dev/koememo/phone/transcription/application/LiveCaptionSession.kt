package dev.koememo.phone.transcription.application

import dev.koememo.phone.transcription.domain.CaptionStatus
import dev.koememo.phone.transcription.domain.LiveCaption
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.asr.streaming.PcmFormat
import dev.koememo.asr.streaming.withInputFormat
import dev.koememo.asr.streaming.AsrUpdate
import dev.koememo.asr.streaming.PcmTranscriptStream
import io.github.bardielz.fieldsignalkit.media.Pcm16Queue
import java.util.concurrent.TimeoutException

internal class LiveCaptionSession(
    private val open: ((AsrUpdate) -> Unit) -> PcmTranscriptStream,
    private val append: (LiveLine) -> Unit,
    private val publish: (LiveCaption) -> Unit,
    private val reportFailure: (Throwable) -> Unit,
    private val input: PcmFormat = PcmFormat(RATE),
    private val drainMs: Long = 5000,
) : AutoCloseable {
    companion object { const val RATE = 16000 }
    init { require(drainMs > 0) }
    private val queue = Pcm16Queue(input.channels)
    private val events = Any()
    @Volatile private var detached = false
    @Volatile private var failed = false
    private var closed = false
    private var finalizedThrough = 0L
    // Bound the live reading window. The journal retains the entire recording.
    private var recent = emptyList<LiveLine>()
    private val worker = Thread({ AsrLanes.live { recognize() } }, "KoeMemoLiveASR").apply { start() }

    /** Called on the capture thread. The recorder reuses its source buffer. */
    fun offer(bytes: ByteArray, count: Int) {
        queue.offer(bytes, count, failed)
    }

    private inline fun event(action: () -> Unit) = synchronized(events) {
        if (!detached) action()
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
            if (detached) return
            event { publish(LiveCaption(notice = CaptionStatus.LOADING)) }
            var base = 0L
            open { update ->
                event {
                    if (update.isFinal && update.text.isNotBlank())
                        save("sentence", base + update.startSample, base + update.endSample, update.text)
                    else publish(LiveCaption(recent, update.text))
                    if (update.isFinal) finalizedThrough = base + update.endSample
                }
            }.withInputFormat(input).use { decoder ->
                event { publish(LiveCaption(notice = CaptionStatus.LISTENING)) }
                while (!detached) {
                    val more = queue.read { frame, pcm ->
                        if (detached) return@read
                        if (frame > consumed) {
                            decoder.finish()
                            if (detached) return@read
                            event { save("gap", input.captionSamples(consumed), input.captionSamples(frame)) }
                            decoder.reset()
                            base = input.captionSamples(frame)
                        }
                        if (!detached) decoder.accept(pcm)
                        consumed = frame + pcm.size / input.channels
                    }
                    if (!more) break
                }
                if (detached) return
                decoder.finish()
                event {
                    if (queue.frames > consumed) save("gap", input.captionSamples(consumed), input.captionSamples(queue.frames))
                    if (recent.isEmpty()) publish(LiveCaption(notice = CaptionStatus.EMPTY))
                }
            }
        } catch (e: Exception) {
            failure(input.captionSamples(consumed), e)
        } catch (e: LinkageError) {
            failure(input.captionSamples(consumed), e)
        }
    }
    private fun failure(at: Long, error: Throwable) = event {
        failed = true
        reportFailure(error)
        runCatching { save("error", at, at) }
        publish(LiveCaption(notice = CaptionStatus.FAILED))
    }
    fun finishInput() = queue.finishInput()

    // The owner thread alone releases native state. A blocked decoder may outlive this session.
    @Synchronized override fun close() {
        if (closed) return
        finishInput()
        try { worker.join(drainMs) }
        catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        synchronized(events) {
            detached = true
            closed = true
            val endSample = input.captionSamples(queue.frames)
            val timeout = worker.isAlive
            if (timeout) reportFailure(TimeoutException("Live transcript drain expired"))
            if ((failed || timeout) && endSample > finalizedThrough) {
                runCatching { save("gap", finalizedThrough, endSample, notice = CaptionStatus.FAILED) }
                    .onFailure(reportFailure)
            }
        }
    }
}
