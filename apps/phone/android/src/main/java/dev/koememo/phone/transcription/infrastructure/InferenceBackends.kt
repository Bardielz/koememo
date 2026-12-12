package dev.koememo.phone.transcription.infrastructure

internal data class InferenceTarget(val device: String, val environment: Map<String, String> = emptyMap(),
    val readyToken: String = "ready", val executable: String? = null, val checkWeightMemory: Boolean = false)

internal fun interface InferenceProvider {
    fun target(capability: InferenceCapability, libraryPath: String): InferenceTarget?
}

internal class InferenceBackends(private val providers: List<InferenceProvider>, private val libraryPath: String) : InferenceCapabilities {
    fun target(capability: InferenceCapability) = providers.firstNotNullOfOrNull { it.target(capability, libraryPath) }
    override fun offers(capability: InferenceCapability) = target(capability) != null
}
