package dev.koememo.phone.transcription.infrastructure

import dev.koememo.phone.transcription.application.InferenceCapability
import dev.koememo.phone.transcription.application.InferenceCapabilities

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

/** Runtime placement is checked by the native worker before publishing any accelerated result. */
internal class SnapdragonInference(private val soc: String) : InferenceProvider {
    override fun target(capability: InferenceCapability, libraryPath: String): InferenceTarget? {
        val verified = soc.equals("SM8650", ignoreCase = true)
        val environment = mapOf("LD_LIBRARY_PATH" to "$libraryPath:/vendor/lib64:/vendor/lib64/egl",
            "ADSP_LIBRARY_PATH" to "$libraryPath;/vendor/lib/rfsa/adsp;/vendor/dsp;/dsp")
        return when (capability) {
            InferenceCapability.OFFLINE_CPU -> if (verified) InferenceTarget("CPU", environment, checkWeightMemory = true) else null
            InferenceCapability.LIVE_SINGLE_CPU -> if (verified) InferenceTarget("CPU") else null
            InferenceCapability.OFFLINE_GPU -> InferenceTarget("GPUOpenCL", environment)
            InferenceCapability.OFFLINE_NPU -> InferenceTarget("HTP0", environment)
            InferenceCapability.NOTES_NPU, InferenceCapability.EMBEDDINGS_NPU -> if (verified) {
                val env = environment + ("KOE_USE_HTP" to "1")
                InferenceTarget("HTP0", if (capability == InferenceCapability.NOTES_NPU)
                    env + ("GGML_HEXAGON_HOSTBUF" to "0") else env, readyToken = "HTP0")
            } else null
            else -> null
        }
    }
}
