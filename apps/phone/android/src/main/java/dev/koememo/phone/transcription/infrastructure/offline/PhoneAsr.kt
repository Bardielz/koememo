package dev.koememo.phone.transcription.infrastructure.offline

import dev.koememo.phone.transcription.infrastructure.InferenceMetrics
import io.github.bardielz.fieldsignalkit.runtime.InferenceRequest
import io.github.bardielz.fieldsignalkit.runtime.ExecutionReceipt
import io.github.bardielz.fieldsignalkit.runtime.selectEngine
import io.github.bardielz.fieldsignalkit.runtime.Workload
import android.os.SystemClock
import dev.koememo.phone.transcription.domain.RecognitionResult
import android.content.Context
import android.net.Uri
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import dev.koememo.phone.transcription.infrastructure.InferenceCapabilities
import java.util.concurrent.CancellationException
import dev.koememo.asr.streaming.AsrRuntime
import dev.koememo.asr.streaming.GgufAsrFamily
import dev.koememo.asr.streaming.GgufAsrWorker
import dev.koememo.phone.R
import dev.koememo.phone.bootstrap.PhoneInference
import dev.koememo.phone.transcription.infrastructure.InferenceCapability
import dev.koememo.phone.transcription.infrastructure.requireWeightMemory
import java.io.Closeable
import java.io.File

internal enum class AsrFamily(val label: String, val modelId: String, val encoder: String = "", val decoder: String = "",
                              private val encoderSha: String = "", private val decoderSha: String = "") {
    SENSE("SenseVoice", AsrModel.ID),
    FUN("Fun-ASR-Nano-2512", "fun-asr-nano-2512-q8", "funasr-encoder-f16.gguf", "qwen3-0.6b-q8_0.gguf",
        "f92f91d01a24fbed6c863495b2ee8c6a6788144a02858b75743f0946668de8a2", "819f385dc0e035dccc3d9e7edaf6b7b044b8ba7ace63cbcbf84c7e397eecbf27"),
    QWEN_SMALL("Qwen3-ASR-0.6B", "qwen3-asr-0.6b-q8", "mmproj-Qwen3-ASR-0.6B-Q8_0.gguf", "Qwen3-ASR-0.6B-Q8_0.gguf",
        "3b5e371a03e7d14bc1b5a66f38ff3c5eec3a99b3f96deb72b3814da9adafb16d", "05c9e10cecb37f6fc0cac0e786195dba82f12c15021f0b8a09473dbf3b6f090d"),
    YOUDAO("NetEase Youdao Confucius4-R2T2", "confucius4-r2t2-q8",
        "mmproj-Confucius4-R2T2-Q8_0.gguf", "Confucius4-R2T2-Q8_0.gguf",
        "8dc2c67e6a0484114928142d098db7ad94ae9f34c78948ef9d37a9678418cb65", "151097e43957a19984ea7de66e8144ce69b95039eb31c93da4f58db367e455c3"),
    QWEN("Qwen3-ASR-1.7B", "qwen3-asr-1.7b-q8", "mmproj-Qwen3-ASR-1.7B-Q8_0.gguf", "Qwen3-ASR-1.7B-Q8_0.gguf",
        "24eaf9a96fa94fe36ed0c1de68d44cccdb3f2229ee614e5b1b5bab951bc37883", "cd5f5ce9d7c9c03ff47d54d7f2726e63a39e61e3001640c5d08b6e4d3aed1e6d");

    fun displayName(context: Context) = if (this == YOUDAO) context.getString(R.string.youdao_r2t2) else label

    fun directory(context: Context) = File(context.filesDir, modelId)
    val weights get() = if (this == SENSE) AsrModel.files else mapOf(encoder to encoderSha, decoder to decoderSha)
    fun installed(context: Context) = modelReady(directory(context), weights.keys)
    fun install(context: Context, tree: Uri) {
        importModel(context, tree, modelId, weights)
    }
}

internal enum class AsrProcessor(val label: String, val capability: InferenceCapability?) {
    CPU("CPU", InferenceCapability.OFFLINE_CPU), GPU("GPU", InferenceCapability.OFFLINE_GPU),
    NPU("NPU", InferenceCapability.OFFLINE_NPU), AUTO("Auto", null)
}

internal fun AsrProcessor.candidates(backends: InferenceCapabilities): List<AsrProcessor> {
    val order = if (this == AsrProcessor.AUTO) listOf(AsrProcessor.NPU, AsrProcessor.GPU, AsrProcessor.CPU)
        else listOf(this)
    return order.filter { backends.offers(requireNotNull(it.capability)) }
}

internal fun <T> startOfflineBackend(candidates: List<AsrProcessor>, failed: (AsrProcessor, Exception) -> Unit,
                                     start: (AsrProcessor) -> T): T {
    return startBackend(InferenceRequest(Workload.TRANSCRIBE, "offline"), candidates, failed, start)
}

private fun <T> startBackend(request: InferenceRequest, candidates: List<AsrProcessor>,
                             failed: (AsrProcessor, Exception) -> Unit, start: (AsrProcessor) -> T): T =
    selectEngine(request, candidates, { error ->
        error !is CancellationException && error !is InterruptedException && !Thread.currentThread().isInterrupted
    }, failed) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        start(it)
    }

internal data class AsrChoice(val family: AsrFamily, val processor: AsrProcessor) {
    val key get() = if (family == AsrFamily.SENSE) AsrModel.ID else family.modelId + "-" + processor.name.lowercase()
    val label get() = family.label + " · " + processor.label
    fun displayName(context: Context) = family.displayName(context) + " · " +
        if (processor == AsrProcessor.AUTO) context.getString(R.string.asr_auto_backend) else processor.label
    companion object {
        val legacy = AsrChoice(AsrFamily.SENSE, AsrProcessor.CPU)
        val choices = listOf(legacy) + AsrFamily.entries.filter { it != AsrFamily.SENSE }.flatMap { family ->
            AsrProcessor.entries.map { AsrChoice(family, it) }
        }
        fun known(key: String?) = if (key == null) legacy else choices.find { it.key == key }
        fun from(key: String?) = known(key) ?: legacy
    }
}

internal interface PhoneRecognizer : Closeable {
    fun transcribe(samples: FloatArray, rate: Int): String
    fun recognize(samples: FloatArray, rate: Int): RecognitionResult = RecognitionResult(transcribe(samples, rate))
}

private val idleSense = IdleRecognizerCache<OfflineRecognizer>(60_000L) { it.release() }

internal fun PhoneRecognizer.recognizeWindow(samples: FloatArray, rate: Int): RecognitionResult =
    if (samples.all { it == 0f }) RecognitionResult("") else recognize(samples, rate)

internal fun openRecognizer(context: Context, choice: AsrChoice, metrics: InferenceMetrics? = null,
                            cancelled: () -> Boolean = { false }): PhoneRecognizer {
    check(choice.family.installed(context)) { context.getString(R.string.live_model_missing) }
    if (choice.family != AsrFamily.SENSE) return NativeAsr(choice.openWorker(context, Workload.TRANSCRIBE, metrics, cancelled))
    verifyForLoad(choice.family.directory(context), choice.family.weights, cancelled)
    val engine = idleSense.take() ?: LocalTranscription.recognizer(context)
    return object : PhoneRecognizer {
        override fun transcribe(samples: FloatArray, rate: Int) = recognize(samples, rate).text
        override fun recognize(samples: FloatArray, rate: Int): RecognitionResult {
            val stream = engine.createStream()
            try {
                stream.acceptWaveform(samples, rate)
                engine.decode(stream)
                val result = engine.getResult(stream)
                return RecognitionResult.aligned(result.text.trim(), result.tokens, result.timestamps,
                    result.durations, (samples.size * 1000L / rate).toInt())
            } finally { stream.release() }
        }
        private var closed = false
        override fun close() {
            if (!closed) {
                closed = true
                idleSense.put(engine)
            }
        }
    }
}

internal fun AsrFamily.ggufFamily() = when (this) {
    AsrFamily.FUN -> GgufAsrFamily.FUN
    AsrFamily.QWEN_SMALL, AsrFamily.QWEN, AsrFamily.YOUDAO -> GgufAsrFamily.QWEN
    AsrFamily.SENSE -> error("SenseVoice uses the ONNX recognizer")
}

internal fun AsrChoice.runtime(context: Context): AsrRuntime {
    val target = checkNotNull(PhoneInference.backends(context).target(requireNotNull(processor.capability))) {
        context.getString(R.string.unavailable_processor, processor.label)
    }
    val model = family.directory(context)
    if (target.checkWeightMemory) requireWeightMemory(context, family.label,
        File(model, family.encoder).length() + File(model, family.decoder).length())
    return AsrRuntime(target.executable ?: "libkoe_asr.so", target.device, target.environment)
}

internal fun AsrChoice.openWorker(context: Context, kind: Workload, metrics: InferenceMetrics?,
                                  cancelled: () -> Boolean = { false }): GgufAsrWorker {
    val model = family.directory(context)
    verifyForLoad(model, family.weights, cancelled)
    val request = InferenceRequest(kind, family.modelId, processor == AsrProcessor.AUTO)
    val options = processor.candidates(PhoneInference.capabilities(context))
    check(options.isNotEmpty()) { context.getString(R.string.unavailable_processor, processor.label) }
    return startBackend(request, options, { candidate, error ->
        Log.w("KoeMemoASR", candidate.label + " initialization failed", error)
    }) { candidate ->
        if (cancelled()) throw CancellationException()
        val start = SystemClock.elapsedRealtime()
        fun report(worker: GgufAsrWorker?, error: Exception?) {
            metrics?.record(if (worker == null) "load_failed" else "ready",
                ExecutionReceipt(request, candidate.label, worker?.placement, SystemClock.elapsedRealtime() - start,
                    candidate != options.first(), error?.javaClass?.simpleName))
        }
        try {
            GgufAsrWorker(context, family.ggufFamily(), File(model, family.encoder), File(model, family.decoder),
                copy(processor = candidate).runtime(context)).also { report(it, null) }
        } catch (error: Exception) {
            report(null, error)
            throw error
        }
    }
}

private class NativeAsr(private val worker: GgufAsrWorker) : PhoneRecognizer {
    override fun transcribe(samples: FloatArray, rate: Int) = worker.transcribe(samples, rate)
    override fun close() = worker.close()
}
