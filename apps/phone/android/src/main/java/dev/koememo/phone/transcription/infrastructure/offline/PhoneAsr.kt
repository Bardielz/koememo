package dev.koememo.phone.transcription.infrastructure.offline

import dev.koememo.phone.transcription.domain.RecognitionResult
import android.content.Context
import android.net.Uri
import dev.koememo.phone.R
import dev.koememo.phone.bootstrap.PhoneInference
import dev.koememo.phone.transcription.application.InferenceCapability
import dev.koememo.phone.transcription.infrastructure.requireWeightMemory
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal enum class AsrFamily(val label: String, val modelId: String, val encoder: String = "", val decoder: String = "",
                              private val encoderSha: String = "", private val decoderSha: String = "") {
    SENSE("SenseVoice", AsrModel.ID),
    FUN("Fun-ASR-Nano-2512", "fun-asr-nano-2512-q8", "funasr-encoder-f16.gguf", "qwen3-0.6b-q8_0.gguf",
        "f92f91d01a24fbed6c863495b2ee8c6a6788144a02858b75743f0946668de8a2", "819f385dc0e035dccc3d9e7edaf6b7b044b8ba7ace63cbcbf84c7e397eecbf27"),
    QWEN_SMALL("Qwen3-ASR-0.6B", "qwen3-asr-0.6b-q8", "mmproj-Qwen3-ASR-0.6B-Q8_0.gguf", "Qwen3-ASR-0.6B-Q8_0.gguf",
        "3b5e371a03e7d14bc1b5a66f38ff3c5eec3a99b3f96deb72b3814da9adafb16d", "05c9e10cecb37f6fc0cac0e786195dba82f12c15021f0b8a09473dbf3b6f090d"),
    QWEN("Qwen3-ASR-1.7B", "qwen3-asr-1.7b-q8", "mmproj-Qwen3-ASR-1.7B-Q8_0.gguf", "Qwen3-ASR-1.7B-Q8_0.gguf",
        "24eaf9a96fa94fe36ed0c1de68d44cccdb3f2229ee614e5b1b5bab951bc37883", "cd5f5ce9d7c9c03ff47d54d7f2726e63a39e61e3001640c5d08b6e4d3aed1e6d");

    fun directory(context: Context) = File(context.filesDir, modelId)
    fun install(context: Context, tree: Uri) {
        if (this == SENSE) AsrModel.import(context, tree)
        else importModel(context, tree, modelId, mapOf(encoder to encoderSha, decoder to decoderSha))
    }
}

internal enum class AsrProcessor(val label: String, val capability: InferenceCapability) {
    CPU("CPU", InferenceCapability.OFFLINE_CPU), GPU("GPU", InferenceCapability.OFFLINE_GPU),
    NPU("NPU", InferenceCapability.OFFLINE_NPU)
}

internal data class AsrChoice(val family: AsrFamily, val processor: AsrProcessor) {
    val key get() = if (family == AsrFamily.SENSE) AsrModel.ID else family.modelId + "-" + processor.name.lowercase()
    val label get() = family.label + " · " + processor.label
    companion object {
        val legacy = AsrChoice(AsrFamily.SENSE, AsrProcessor.CPU)
        val choices = listOf(legacy) + AsrFamily.entries.filter { it != AsrFamily.SENSE }.flatMap { family ->
            AsrProcessor.entries.map { AsrChoice(family, it) }
        }
        fun from(key: String?) = if (key == null) legacy else choices.first { it.key == key }
    }
}

internal interface PhoneRecognizer : Closeable {
    fun transcribe(samples: FloatArray, rate: Int): String
    fun recognize(samples: FloatArray, rate: Int): RecognitionResult = RecognitionResult(transcribe(samples, rate))
}

internal fun openRecognizer(context: Context, choice: AsrChoice): PhoneRecognizer {
    if (choice.family != AsrFamily.SENSE) return NativeAsr(context, choice)
    val engine = LocalTranscription.recognizer(context)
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
        override fun close() = engine.release()
    }
}

/** The worker protocol uses little-endian floats with a big-endian count header. */
internal class WorkerPcmWriter {
    private val pcm = ByteBuffer.allocate(32 * 1024).order(ByteOrder.LITTLE_ENDIAN)
    private val floats = pcm.asFloatBuffer()

    fun write(output: OutputStream, samples: FloatArray) {
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(floats.capacity(), samples.size - offset)
            floats.clear()
            floats.put(samples, offset, count)
            output.write(pcm.array(), 0, count * Float.SIZE_BYTES)
            offset += count
        }
    }
}

private class NativeAsr(context: Context, private val choice: AsrChoice) : PhoneRecognizer {
    private val workerModel = when (choice.family) {
        AsrFamily.FUN -> "fun"
        AsrFamily.QWEN_SMALL, AsrFamily.QWEN -> "qwen"
        AsrFamily.SENSE -> error("SenseVoice uses the ONNX recognizer")
    }
    private val process: Process
    private val reader: DataInputStream
    private val writer: DataOutputStream
    private val pcm = WorkerPcmWriter()
    @Volatile private var diagnostic = ""
    init {
        val lib = File(context.applicationInfo.nativeLibraryDir)
        val family = choice.family
        val model = family.directory(context)
        val target = checkNotNull(PhoneInference.backends(context).target(choice.processor.capability)) {
            context.getString(R.string.unavailable_processor, choice.processor.label)
        }
        val binary = File(lib, target.executable ?: "libkoe_asr.so")
        check(binary.canExecute()) { "当前设备未安装 ARM64 识别运行库" }
        val encoder = File(model, family.encoder)
        val decoder = File(model, family.decoder)
        if (target.checkWeightMemory) requireWeightMemory(context, family.label, encoder.length() + decoder.length())
        val builder = ProcessBuilder(binary.path, workerModel, target.device, encoder.path, decoder.path)
        builder.directory(context.cacheDir)
        builder.environment().putAll(target.environment)
        process = builder.start()
        reader = DataInputStream(process.inputStream.buffered())
        writer = DataOutputStream(process.outputStream.buffered())
        kotlin.concurrent.thread(isDaemon = true, name = "ASR diagnostics") {
            runCatching { process.errorStream.bufferedReader().useLines { lines ->
                lines.forEach { line -> if (line.startsWith("KoeMemo ASR:")) diagnostic = line.take(180) }
            } }
        }
        try { check(receive() == "ready") { "模型初始化失败" } }
        catch (e: Exception) { close(); throw e }
    }
    private fun receive(): String = try {
        val size = reader.readInt()
        check(size in 0..65536) { "识别进程返回了无效的结果长度" }
        val bytes = ByteArray(size)
        reader.readFully(bytes)
        bytes.toString(Charsets.UTF_8)
    } catch (e: java.io.IOException) {
        throw IllegalStateException("${choice.label} 推理进程已退出 ${diagnostic}", e)
    }
    override fun transcribe(samples: FloatArray, rate: Int): String {
        writer.writeInt(rate)
        writer.writeInt(samples.size)
        pcm.write(writer, samples)
        writer.flush()
        val text = receive()
        return (if (workerModel == "qwen") text.substringAfter("<asr_text>") else text).trim()
    }
    override fun close() {
        runCatching { writer.close() }
        process.destroy()
        runCatching { reader.close() }
    }
}
