package dev.koememo.phone.transcription.infrastructure.lab

import dev.koememo.phone.transcription.infrastructure.InferenceMetrics
import dev.koememo.phone.transcription.infrastructure.offline.verifyForLoad
import dev.koememo.phone.transcription.infrastructure.offline.modelReady
import dev.koememo.phone.transcription.infrastructure.withPortableFallback
import io.github.bardielz.fieldsignalkit.runtime.Workload
import io.github.bardielz.fieldsignalkit.runtime.InferenceEngine
import io.github.bardielz.fieldsignalkit.runtime.InferenceRequest
import io.github.bardielz.fieldsignalkit.runtime.Placement
import io.github.bardielz.fieldsignalkit.runtime.ExecutionReceipt
import android.os.SystemClock
import android.content.Context
import android.net.Uri
import android.util.Log
import dev.koememo.phone.R
import dev.koememo.phone.bootstrap.PhoneInference
import dev.koememo.phone.transcription.infrastructure.InferenceCapability
import dev.koememo.phone.transcription.infrastructure.InferenceUnavailable
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.domain.sourceTime
import dev.koememo.phone.transcription.infrastructure.offline.hex
import dev.koememo.phone.transcription.infrastructure.offline.importModel
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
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

internal enum class TranscriptBackend(val label: String) {
    CPU("CPU"), HTP("NPU");
    fun capability(model: TranscriptModel) = when (this) {
        CPU -> if (model.embedding) InferenceCapability.EMBEDDINGS_CPU else InferenceCapability.NOTES_CPU
        HTP -> if (model.embedding) InferenceCapability.EMBEDDINGS_NPU else InferenceCapability.NOTES_NPU
    }
}

// The child only reads local files. Closing it also interrupts a blocked inference read.
internal class TranscriptWorker(context: Context, val model: TranscriptModel,
                                val backend: TranscriptBackend = TranscriptBackend.CPU,
                                private val kind: Workload = if (model.embedding) Workload.EMBED else Workload.SUMMARY,
                                private val fallback: Boolean = false,
                                cancelled: () -> Boolean = { false }) : Closeable, InferenceEngine<String, ByteArray> {
    private val metrics = InferenceMetrics.enabled(context, model.name)
    private val start = SystemClock.elapsedRealtime()
    init { model.verify(context, cancelled) }
    override val placement get() = if (ready) Placement(null, target.device) else null
    private val lib = File(context.applicationInfo.nativeLibraryDir)
    private val target = PhoneInference.backends(context).target(backend.capability(model))
        ?: throw InferenceUnavailable(context.getString(R.string.unavailable_processor, backend.label))
    private val process = ProcessBuilder(File(lib, target.executable ?: "libkoe_transcript.so").path,
        if (model.embedding) "embed" else "notes", model.file(context).path).apply {
        directory(context.cacheDir)
        environment().putAll(target.environment)
        redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
    }.let { builder ->
        try { builder.start() } catch (error: IOException) { throw InferenceUnavailable("无法启动 ${backend.label}", error) }
    }
    private val reader = DataInputStream(process.inputStream.buffered())
    private val writer = DataOutputStream(process.outputStream.buffered())
    private var ready = false
    private fun receive(): ByteArray {
        val n = reader.readInt()
        require(n in 0..65536) { "模型返回无效长度" }
        return ByteArray(n).also(reader::readFully)
    }
    fun initialize() {
        if (ready) return
        try {
            if (receive().decodeToString() != target.readyToken) throw InferenceUnavailable("未确认 ${backend.label} 模型分配")
            ready = true
            metrics?.record("ready", ExecutionReceipt(InferenceRequest(kind, model.sha), backend.name, placement,
                SystemClock.elapsedRealtime() - start, fallback))
            Log.i("KoeMemoGemma", "model=${model.name} backend=${backend.name} initialized")
        } catch (error: IOException) { throw InferenceUnavailable("${backend.label} 模型初始化失败", error) }
    }
    override fun run(input: String): ByteArray {
        initialize()
        val bytes = input.encodeToByteArray()
        require(bytes.size in 1..65536) { "文字超过单次输入范围" }
        try {
            writer.writeInt(bytes.size); writer.write(bytes); writer.flush()
            return receive()
        } catch (error: IOException) { throw InferenceUnavailable("${backend.label} 推理进程已退出", error) }
    }
    override fun close() {
        process.destroyForcibly()
        runCatching { writer.close() }; runCatching { reader.close() }
        runCatching { process.waitFor() }
    }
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
    return if (enabled && PhoneInference.capabilities(context).offers(TranscriptBackend.HTP.capability(model)))
        TranscriptBackend.HTP else TranscriptBackend.CPU
}

/** Only retry the current unpublished prompt. A backend failure cannot replay prior edits. */
internal class TextEngine(private val context: Context, private val model: TranscriptModel,
                          private val kind: Workload, private val stopped: () -> Boolean) :
    InferenceEngine<String, ByteArray> {
    private val first = preferredBackend(context, model)
    private var next = first
    @Volatile private var active: TranscriptWorker? = null
    override val placement get() = active?.placement
    override fun run(input: String) = withPortableFallback(next, TranscriptBackend.CPU, { !stopped() }, {
        close()
        next = TranscriptBackend.CPU
    }) { backend ->
        if (stopped()) throw java.util.concurrent.CancellationException()
        val engine = active ?: TranscriptWorker(context, model, backend, kind, backend != first, stopped).also { active = it }
        if (stopped()) throw java.util.concurrent.CancellationException()
        engine.run(input)
    }
    override fun close() {
        active?.close()
        active = null
    }
}
