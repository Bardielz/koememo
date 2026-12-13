package dev.koememo.phone.transcription.infrastructure.lab

import io.github.bardielz.fieldsignalkit.android.inference.AndroidTextEngine
import io.github.bardielz.fieldsignalkit.android.inference.TextProcessor
import dev.koememo.phone.transcription.infrastructure.InferenceMetrics
import io.github.bardielz.fieldsignalkit.android.inference.verifyForLoad
import dev.koememo.phone.transcription.infrastructure.offline.modelReady
import io.github.bardielz.fieldsignalkit.runtime.Workload
import io.github.bardielz.fieldsignalkit.runtime.InferenceEngine
import io.github.bardielz.fieldsignalkit.runtime.InferenceRequest
import android.content.Context
import dev.koememo.phone.transcription.infrastructure.LargeModels
import dev.koememo.phone.transcription.infrastructure.WarmModel
import io.github.bardielz.fieldsignalkit.android.inference.InferenceUnavailable
import android.net.Uri
import io.github.bardielz.fieldsignalkit.android.inference.AndroidInference
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.domain.sourceTime
import dev.koememo.phone.transcription.infrastructure.offline.hex
import dev.koememo.phone.transcription.infrastructure.offline.importModel
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

internal enum class TranscriptModel(val title: String, val filename: String, val sha: String) {
    MEETING("Meeting Agent 中文", "gemma-4-E2B-meeting-agent-zh-Q4_0.gguf", "560041008644c58501e28af80da46ecfdae250381442d1784e0d016dd499946c"),
    BASE("Gemma 4 E2B 原版", "gemma-4-E2B_q4_0-it.gguf", "fa401b55b07ee70a54c6dae3903c783a6e65064312529ea57175cb5f8dec6634"),
    EMBED1("EmbeddingGemma 1", "embeddinggemma-300M-Q8_0.gguf", "b5ce9d77a3fc4b3b39ccb5643c36777911cc4eb46a66962eadfa3f5f60490d63"),
    EMBED2("EmbeddingGemma 2", "embeddinggemma-2-Q8_0.gguf", "2188ac1deca4b77dffefd603c2776a9d76d9d74ec01841392982ebb840b09135");
    val embedding get() = this == EMBED1 || this == EMBED2
    private val directory get() = "transcript-model-" + sha.take(16)
    fun file(context: Context) = File(File(context.filesDir, directory), filename)
    private fun weights(): Map<String, String> {
        val files = mutableMapOf(filename to sha)
        if (this == MEETING) files["system_prompt.txt"] = "11e5e1dcc358cc62f47a7d8185676b1850d6dd204b8005648fc116236a4914ef"
        return files
    }
    fun install(context: Context, tree: Uri) = importModel(context, tree, directory, weights())
    fun installed(context: Context) = modelReady(File(context.filesDir, directory), weights().keys)
    fun verify(context: Context, cancelled: () -> Boolean) {
        check(installed(context))
        verifyForLoad(File(context.filesDir, directory), weights(), cancelled)
    }
}

internal typealias TranscriptBackend = TextProcessor

/** Product code owns the installed model and log opt-in. The kit owns execution and teardown. */
internal class TranscriptWorker(context: Context, model: TranscriptModel,
                                backend: TranscriptBackend = TranscriptBackend.CPU,
                                kind: Workload = if (model.embedding) Workload.EMBED else Workload.SUMMARY,
                                allowFallback: Boolean = false, cancelled: () -> Boolean = { false }) :
    Closeable, InferenceEngine<String, ByteArray> {
    private val metrics = InferenceMetrics.enabled(context, model.name)
    init { model.verify(context, cancelled) }
    private val engine = AndroidTextEngine(context, InferenceRequest(kind, model.sha, allowFallback), model.file(context),
        preferred = backend, cancelled = cancelled) { event ->
        metrics?.record(if (event.failure == null) "ready" else "load_failed", event)
    }
    override val placement get() = engine.placement
    fun initialize() = engine.initialize()
    override fun run(input: String) = engine.run(input)
    override fun close() = engine.close()
}

internal fun stableDigest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).hex()

internal fun embeddingVector(bytes: ByteArray): FloatArray {
    require(bytes.size == 768 * 4) { "向量尺寸不匹配" }
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(768).also {
        buffer.get(it)
        require(it.all(Float::isFinite) && it.sumOf { v -> v.toDouble() * v } in 0.99..1.01) { "向量无效" }
    }
}

internal fun meetingPrompt(system: String, lines: List<TranscriptLine>): String {
    val transcript = lines.joinToString("\n") { "[${sourceTime(it.start)}] ${it.speaker}　${it.text}" }
    // Escape delimiter-looking content in a recording before parsing template tokens.
    return "<|turn>system\n${system.trim()}<turn|>\n<|turn>user\n" +
        transcript.replace("<", "＜") + "<turn|>\n<|turn>model\n"
}

internal data class MeetingNote(val start: Int, val category: String, val body: String)
internal fun meetingNotes(raw: String, lines: List<TranscriptLine>): List<MeetingNote> {
    val times = lines.associate { sourceTime(it.start) to it.start }
    val pattern = Regex("""NOTE\s+\[([^\]]+)]\s*\((DECISION|ACTION|NUMBER|OPEN-ISSUE|-)\)\s*(.+)""")
    val actions = raw.trim().lines().filter { it.isNotBlank() }.map(String::trim)
    require(actions.lastOrNull() == "NEXT") { "缺少结束标记，请核对模型原始输出" }
    return actions.dropLast(1).map { action ->
        val m = requireNotNull(pattern.matchEntire(action)) { "动作格式无法验证" }
        MeetingNote(requireNotNull(times[m.groupValues[1]]) { "引用时间未出现在输入中" }, m.groupValues[2], m.groupValues[3])
    }
}


internal fun preferredBackend(context: Context, model: TranscriptModel): TranscriptBackend {
    val enabled = context.getSharedPreferences("transcript-inference", Context.MODE_PRIVATE).getBoolean("prefer_htp", true)
    return TextProcessor.preferred(AndroidInference.capabilities(context), model.embedding, enabled)
}

internal class TextEngine(context: Context, private val model: TranscriptModel,
                          private val kind: Workload, private val requested: TranscriptBackend? = null,
                          private val stopped: () -> Boolean) : InferenceEngine<String, ByteArray> {
    private val app = context.applicationContext
    @Volatile private var closed = false
    @Volatile private var lease: WarmModel<Closeable>.Lease? = null
    override val placement get() = (lease?.model as? TranscriptWorker)?.placement

    private fun acquire(): WarmModel<Closeable>.Lease {
        lease?.let { return it }
        LargeModels.register(app)
        val backend = requested ?: preferredBackend(app, model)
        val file = model.file(app)
        val key = "text/${model.sha}/$backend/${requested == null}/${LargeModels.stamp(file)}"
        val next = LargeModels.pool.Lease(key, stopped) { cancel ->
            TranscriptWorker(app, model, backend, kind, allowFallback = requested == null, cancelled = cancel)
        }
        synchronized(this) {
            if (closed) throw java.util.concurrent.CancellationException()
            lease = next
        }
        return next
    }

    override fun run(input: String): ByteArray {
        var reused = false
        return try {
            acquire().useModel { engine, warm ->
                reused = warm
                if (warm) InferenceMetrics.enabled(app, model.name)?.record("reuse")
                (engine as TranscriptWorker).run(input)
            }
        } catch (e: InferenceUnavailable) {
            if (!reused || closed || stopped()) throw e
            // A suspended worker process may have died between jobs. Retry only the unpublished call.
            synchronized(this) { lease?.close(); lease = null }
            acquire().useModel { engine, _ -> (engine as TranscriptWorker).run(input) }
        }
    }

    override fun close() {
        val current = synchronized(this) { closed = true; lease.also { lease = null } }
        current?.close()
    }
}
