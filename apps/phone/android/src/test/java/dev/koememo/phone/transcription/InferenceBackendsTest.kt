package dev.koememo.phone.transcription

import dev.koememo.phone.transcription.infrastructure.*
import dev.koememo.phone.transcription.infrastructure.InferenceBackends
import dev.koememo.phone.transcription.infrastructure.InferenceProvider
import dev.koememo.phone.transcription.infrastructure.InferenceTarget
import dev.koememo.phone.transcription.infrastructure.PortableInference
import dev.koememo.phone.transcription.infrastructure.qualcomm.SnapdragonInference
import org.junit.Assert.*
import org.junit.Test

class InferenceBackendsTest {
    @Test fun replacementProvidersOfferIndividualCapabilities() {
        val external = InferenceProvider { task, _ ->
            if (task == InferenceCapability.EMBEDDINGS_NPU) InferenceTarget("example-accelerator") else null
        }
        val registry = InferenceBackends(listOf(external, PortableInference), "/libs")
        assertTrue(registry.offers(InferenceCapability.OFFLINE_CPU))
        assertFalse(registry.offers(InferenceCapability.LIVE_SINGLE_CPU))
        assertFalse(registry.offers(InferenceCapability.NOTES_NPU))
        assertEquals("example-accelerator", registry.target(InferenceCapability.EMBEDDINGS_NPU)?.device)
    }
    @Test fun compatibleSocStillRequiresWorkloadSpecificSupport() {
        fun forSoc(soc: String) = InferenceBackends(listOf(SnapdragonInference(soc), PortableInference), "/libs")
        val verified = forSoc("SM8650")
        assertTrue(verified.offers(InferenceCapability.LIVE_SINGLE_CPU))
        assertEquals("HTP0", verified.target(InferenceCapability.NOTES_NPU)?.readyToken)
        assertEquals("GPUOpenCL", verified.target(InferenceCapability.OFFLINE_GPU)?.device)
        assertFalse(forSoc("other").offers(InferenceCapability.LIVE_SINGLE_CPU))
        assertTrue(InferenceBackends(listOf(PortableInference), "/libs").target(InferenceCapability.OFFLINE_CPU)!!
            .environment.values.none { it.contains("/vendor") })
    }
    @Test fun automaticFallbackRetriesOnceAndHonorsCancellation() {
        val calls = mutableListOf<String>()
        fun attempt(name: String): String {
            calls.add(name)
            if (name == "accelerator") throw InferenceUnavailable("declined")
            return "ok"
        }
        assertEquals("ok", withPortableFallback("accelerator", "cpu", { true }, {}, ::attempt))
        assertEquals(listOf("accelerator","cpu"), calls)
        calls.clear()
        assertThrows(InferenceUnavailable::class.java) {
            withPortableFallback("accelerator", "cpu", { false }, {}, ::attempt)
        }
        assertEquals(listOf("accelerator"), calls)
    }
}
