package dev.koememo.phone.transcription.infrastructure

/** Each offer is for one workload. Supporting embeddings never implies supporting streaming ASR. */
internal enum class InferenceCapability {
    LIVE_SINGLE_CPU, OFFLINE_CPU, OFFLINE_GPU, OFFLINE_NPU, NOTES_CPU, NOTES_NPU, EMBEDDINGS_CPU, EMBEDDINGS_NPU
}

internal fun interface InferenceCapabilities {
    fun offers(capability: InferenceCapability): Boolean
}

internal class InferenceUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Callers retry only work that has not published output, or that is protected by a transaction. */
internal fun <B, T> withPortableFallback(preferred: B, portable: B, canRetry: () -> Boolean,
                                        onFallback: (InferenceUnavailable) -> Unit, run: (B) -> T): T {
    return try { run(preferred) } catch (error: InferenceUnavailable) {
        if (preferred == portable || !canRetry()) throw error
        onFallback(error)
        run(portable)
    }
}
