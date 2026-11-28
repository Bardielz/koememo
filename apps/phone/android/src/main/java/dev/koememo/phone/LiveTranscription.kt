package dev.koememo.phone

import android.content.Context
import androidx.lifecycle.MutableLiveData
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import dev.watchmemory.recording.infrastructure.audio.PcmInput
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject

internal object LiveModel {
    const val ID = "zipformer2-x-asr-160ms-zh-en-int8-20260605"
    const val ENABLED = "streaming_asr_enabled"
    const val DOWNLOAD = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-x-asr-160ms-streaming-zipformer-transducer-zh-en-punct-int8-2026-06-05.tar.bz2"
    val weights = mapOf(
        "encoder.int8.onnx" to "68633dced8b8891be5b9309496cd939bbeba9188f1c1774957196f11a491aa25",
        "decoder.onnx" to "a1cbc9eac2d5e3fb6617a218c67ad6daaa7f4e0fd225f08b2c22ab0413c8c257",
        "joiner.int8.onnx" to "aedb7fa697b2ab43f20499826fff7c997eea7d67db77be97769aeeeb726e63b3",
        "tokens.txt" to "b818a60878b9aae978cbb8ad594acbd403d76d1af2e31ef4197c84e2dbdba27c"
    )
    fun installed(context: Context) = File(context.filesDir, ID).isDirectory
    fun open(context: Context): OnlineRecognizer {
        val dir = File(context.filesDir, ID)
        fun path(name: String) = File(dir, name).absolutePath
        return OnlineRecognizer(config = OnlineRecognizerConfig(modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(path("encoder.int8.onnx"), path("decoder.onnx"), path("joiner.int8.onnx")),
            tokens = path("tokens.txt"), modelType = "zipformer2", numThreads = 2)))
    }
}

/** Sample positions refer to the microphone's 16 kHz PCM, including silence. */
internal data class LiveLine(val kind: String, val start: Long, val end: Long, val text: String) {
    fun label(context: Context) = when (kind) {
        "gap" -> context.getString(R.string.live_gap)
        "error" -> context.getString(R.string.live_failed)
        else -> text
    }
    fun json() = JSONObject().put("kind", kind).put("start_frame", start).put("end_frame", end)
        .put("text", text).toString()
    companion object {
        const val FILE = "live-transcript-v1.jsonl"
        fun read(dir: File): List<LiveLine> = File(dir, FILE).useLines { lines ->
            lines.mapNotNull { line ->
                // A killed writer can leave a partial last line; prior finalized sentences remain usable.
                runCatching { JSONObject(line).let { LiveLine(it.getString("kind"), it.getLong("start_frame"),
                    it.getLong("end_frame"), it.getString("text")) } }.getOrNull()
            }.toList()
        }
    }
}

internal data class LiveCaption(val last: LiveLine? = null, val draft: String = "", val notice: Int = 0) {
    fun label(context: Context): String = if (notice != 0) context.getString(notice)
        else listOfNotNull(last?.label(context), draft.takeIf { it.isNotEmpty() }).joinToString("\n")
}

internal class LiveTranscription(private val context: Context, private val dir: File,
    private val publish: (LiveCaption) -> Unit = { display.postValue(it) }) : AutoCloseable {
    companion object {
        val display = MutableLiveData<LiveCaption>()
        const val RATE = 16000
    }
    private data class Block(val start: Long, val bytes: ByteArray)
    private val queue = ArrayBlockingQueue<Block>(64)
    @Volatile private var ending = false
    @Volatile private var failed = false
    private var produced = 0L // Only the capture thread writes this; ending publishes its final value.
    private var lastLine: LiveLine? = null
    private val worker = Thread(::recognize, "KoeMemoLiveASR").apply { start() }

    fun tap(mic: PcmInput): PcmInput = object : PcmInput by mic {
        override fun read(buffer: ByteArray) = mic.read(buffer).also { size ->
            if (size > 0 && size % 2 == 0) offer(buffer, size)
        }
        // The encoder falls back to its array input when this optional path is unavailable.
        override fun readDirect(buffer: ByteBuffer, length: Int): Int? = null
    }

    /** Called on the capture thread. The recorder reuses its source buffer. */
    fun offer(bytes: ByteArray, count: Int) {
        if (failed || ending || count <= 0) return
        val start = produced
        produced += count / 2
        if (queue.remainingCapacity() > 0) queue.offer(Block(start, bytes.copyOf(count)))
    }

    private fun save(kind: String, start: Long, end: Long, text: String = "") {
        val line = LiveLine(kind, start, end, text)
        File(dir, LiveLine.FILE).appendText(line.json() + "\n")
        lastLine = line
        publish(LiveCaption(last = line))
    }

    private fun recognize() {
        var consumed = 0L
        try {
            publish(LiveCaption(notice = R.string.live_loading))
            val model = LiveModel.open(context)
            try {
                var stream = model.createStream()
                var start = 0L
                var draft = ""
                fun drain() { while (model.isReady(stream)) model.decode(stream) }
                fun finalizeText() {
                    val text = model.getResult(stream).text.trim()
                    if (text.isNotEmpty()) save("sentence", start, consumed, text)
                    draft = ""
                    start = consumed
                }
                fun finishStream() {
                    if (consumed > start) {
                        // Flush acoustic right context without extending the saved recording time.
                        stream.acceptWaveform(FloatArray(RATE * 6 / 10), RATE)
                        stream.inputFinished()
                        drain()
                        finalizeText()
                    }
                }
                try {
                    publish(LiveCaption(notice = R.string.live_listening))
                    while (!ending || queue.isNotEmpty()) {
                        val block = queue.poll(80, TimeUnit.MILLISECONDS) ?: continue
                        if (block.start > consumed) {
                            finishStream()
                            save("gap", consumed, block.start)
                            val next = model.createStream()
                            stream.release()
                            stream = next
                            start = block.start
                        }
                        val pcm = FloatArray(block.bytes.size / 2) { i ->
                            val low = block.bytes[2 * i].toInt() and 255
                            val high = block.bytes[2 * i + 1].toInt() shl 8
                            (low or high).toShort() / 32768f
                        }
                        stream.acceptWaveform(pcm, RATE)
                        consumed = block.start + pcm.size
                        drain()
                        if (model.isEndpoint(stream)) {
                            finalizeText()
                            model.reset(stream)
                        } else {
                            val text = model.getResult(stream).text.trim()
                            if (text != draft) {
                                draft = text
                                publish(LiveCaption(lastLine, draft))
                            }
                        }
                    }
                    finishStream()
                    if (produced > consumed) save("gap", consumed, produced)
                    if (lastLine == null) publish(LiveCaption(notice = R.string.live_empty))
                } finally { stream.release() }
            } finally { model.release() }
        } catch (e: Exception) { failure(consumed, e) }
          catch (e: LinkageError) { failure(consumed, e) }
    }
    private fun failure(at: Long, error: Throwable) {
        failed = true
        android.util.Log.w("KoeMemoLiveASR", "Streaming recognizer stopped: ${error.javaClass.simpleName}")
        runCatching { save("error", at, at) }
        publish(LiveCaption(notice = R.string.live_failed))
    }
    override fun close() { ending = true; worker.join() }
}
