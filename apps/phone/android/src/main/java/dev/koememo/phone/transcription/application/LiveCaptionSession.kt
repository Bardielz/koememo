package dev.koememo.phone.transcription.application

import dev.koememo.phone.transcription.domain.CaptionStatus
import dev.koememo.phone.transcription.domain.LiveCaption
import dev.koememo.phone.transcription.domain.LiveLine
import java.util.concurrent.ArrayBlockingQueue

internal class LiveCaptionSession(
    private val open: () -> StreamingDecoder,
    private val append: (LiveLine) -> Unit,
    private val publish: (LiveCaption) -> Unit,
    private val reportFailure: (Throwable) -> Unit,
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
    // Bound the live reading window. The journal retains the entire recording.
    private var recent = emptyList<LiveLine>()
    private val worker = Thread({ AsrLanes.live { recognize() } }, "KoeMemoLiveASR").apply { start() }

    /** Called on the capture thread. The recorder reuses its source buffer. */
    fun offer(bytes: ByteArray, count: Int) {
        if (failed || ending || count <= 0) return
        val start = produced
        produced += count / 2
        if (queue.remainingCapacity() <= 1) return
        val block = reusable.poll() ?: Block(ByteArray(count))
        if (block.bytes.size < count) block.bytes = ByteArray(count)
        bytes.copyInto(block.bytes, endIndex = count)
        block.start = start
        block.count = count
        queue.offer(block)
    }

    private fun save(kind: String, start: Long, end: Long, text: String = "") {
        val line = LiveLine(kind, start, end, text)
        append(line)
        recent = recent.takeLast(39) + line
        publish(LiveCaption(recent))
    }

    private fun recognize() {
        var consumed = 0L
        try {
            publish(LiveCaption(notice = CaptionStatus.LOADING))
            open().use { decoder ->
                var scratch = FloatArray(0)
                var start = 0L
                var draft = ""

                fun finalizeText() {
                    val text = decoder.text()
                    if (text.isNotEmpty()) save("sentence", start, consumed, text)
                    draft = ""
                    start = consumed
                }
                fun finishStream() {
                    if (consumed > start) {
                        // Flush acoustic right context without extending the saved recording time.
                        decoder.accept(FloatArray(RATE * 6 / 10))
                        decoder.finishInput()
                        decoder.drain()
                        finalizeText()
                    }
                }
                publish(LiveCaption(notice = CaptionStatus.LISTENING))
                while (true) {
                    val block = queue.take()
                    if (block === end) break
                    if (block.start > consumed) {
                        finishStream()
                        save("gap", consumed, block.start)
                        decoder.restart()
                        start = block.start
                    }
                    val frames = block.count / 2
                    val endFrame = block.start + frames
                    if (scratch.size != frames) scratch = FloatArray(frames)
                    for (i in scratch.indices) {
                        val low = block.bytes[2 * i].toInt() and 255
                        val high = block.bytes[2 * i + 1].toInt() shl 8
                        scratch[i] = (low or high).toShort() / 32768f
                    }
                    // Only the copied floats are used beyond this point.
                    reusable.offer(block)
                    decoder.accept(scratch)
                    consumed = endFrame
                    val advanced = decoder.drain()
                    if (decoder.endpoint()) {
                        finalizeText()
                        decoder.nextSentence()
                    } else if (advanced) {
                        val text = decoder.text()
                        if (text != draft) {
                            draft = text
                            publish(LiveCaption(recent, draft))
                        }
                    }
                }
                finishStream()
                if (produced > consumed) save("gap", consumed, produced)
                if (recent.isEmpty()) publish(LiveCaption(notice = CaptionStatus.EMPTY))
            }
        } catch (e: Exception) {
            failure(consumed, e)
        } catch (e: LinkageError) {
            failure(consumed, e)
        }
    }
    private fun failure(at: Long, error: Throwable) {
        failed = true
        reportFailure(error)
        runCatching { save("error", at, at) }
        publish(LiveCaption(notice = CaptionStatus.FAILED))
    }
    override fun close() {
        ending = true
        queue.offer(end)
        worker.join()
    }
}
