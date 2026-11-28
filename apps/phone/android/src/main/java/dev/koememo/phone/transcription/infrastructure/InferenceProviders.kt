package dev.koememo.phone.transcription.infrastructure

import dev.koememo.phone.transcription.application.InferenceCapabilities
import dev.koememo.phone.transcription.application.InferenceCapability

internal data class InferenceTarget(val device: String, val environment: Map<String, String> = emptyMap(),
    val readyToken: String = "ready", val executable: String? = null, val checkWeightMemory: Boolean = false)

internal fun interface InferenceProvider {
    fun target(capability: InferenceCapability, libraryPath: String): InferenceTarget?
}

internal class InferenceBackends(private val providers: List<InferenceProvider>, private val libraryPath: String) : InferenceCapabilities {
    fun target(capability: InferenceCapability) = providers.firstNotNullOfOrNull { it.target(capability, libraryPath) }
    override fun offers(capability: InferenceCapability) = target(capability) != null
}

internal object PortableInference : InferenceProvider {
    override fun target(capability: InferenceCapability, libraryPath: String): InferenceTarget? = when (capability) {
        InferenceCapability.OFFLINE_CPU, InferenceCapability.NOTES_CPU, InferenceCapability.EMBEDDINGS_CPU -> {
            val offline = capability == InferenceCapability.OFFLINE_CPU
            val libraries = if (offline) listOf("ggml-base", "ggml", "llama", "mtmd") else listOf("ggml-base", "ggml", "llama")
            InferenceTarget("CPU", mapOf("LD_LIBRARY_PATH" to libraryPath,
                "LD_PRELOAD" to libraries.joinToString(":") { "$libraryPath/libkoe_portable_$it.so" },
                "KOE_CPU_BACKEND" to "$libraryPath/libkoe_portable_ggml-cpu-android_armv8.0_1.so"),
                executable = if (offline) "libkoe_asr_cpu.so" else "libkoe_transcript.so",
                checkWeightMemory = offline)
        }
        else -> null
    }
}
