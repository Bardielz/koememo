package dev.koememo.phone.transcription

import dev.koememo.phone.transcription.infrastructure.offline.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class OfflineRuntimeTest {
    @Test fun youdaoHasItsOwnModelAndUsesTheQwenWorkerForEachBackend() {
        val family = AsrFamily.YOUDAO
        assertNotEquals(AsrFamily.QWEN.modelId, family.modelId)
        assertEquals(AsrFamily.QWEN.ggufFamily(), family.ggufFamily())
        for (processor in AsrProcessor.entries) {
            val choice = AsrChoice(family, processor)
            assertEquals(choice, AsrChoice.from(choice.key))
            assertTrue(choice in AsrChoice.choices)
        }
    }

    @Test fun borrowedEngineCannotExpireAndOnlyIdleEnginesAreReused() {
        val expired = CountDownLatch(1)
        val released = java.util.concurrent.CopyOnWriteArrayList<Any>()
        val cache = IdleRecognizerCache<Any>(300) { released.add(it); expired.countDown() }
        val a = Any()
        cache.put(a)
        assertSame(a, cache.take())
        assertNull(cache.take())
        val b = Any()
        cache.put(b)
        assertTrue(expired.await(5, TimeUnit.SECONDS))
        assertEquals(listOf(b), released)
        assertNull(cache.take())
    }

    @Test fun digitalSilenceSkipsInferenceButOneQuietSampleIsPreserved() {
        var calls = 0
        val engine = object : PhoneRecognizer {
            override fun transcribe(samples: FloatArray, rate: Int): String { calls++; return "quiet" }
            override fun close() {}
        }
        val samples = FloatArray(1600)
        assertEquals("", engine.recognizeWindow(samples, 16000).text)
        samples[997] = 1f / 32768
        assertEquals("quiet", engine.recognizeWindow(samples, 16000).text)
        assertEquals(1, calls)
    }
}
