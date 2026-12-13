package dev.koememo.phone

import dev.koememo.phone.playback.infrastructure.PcmHandoff
import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test

class PcmHandoffTest {
    @Test fun oneDecodeAndEnhancementIsPrivate() = exercise(false, false)
    @Test fun cancelledProducerReplaysWithoutDuplicates() = exercise(true, false)
    @Test fun laggingReaderFallsBackWithoutBlockingAsr() = exercise(false, true)

    private fun exercise(abort: Boolean, overflow: Boolean) {
        val pipe = PcmHandoff(2)
        val ready = CountDownLatch(1)
        val joined = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        val producer = executor.submit {
            try {
                pipe.read("clip", { false }, { emit ->
                    emit(floatArrayOf(1f))
                    ready.countDown()
                    check(joined.await(5, TimeUnit.SECONDS))
                    if (abort) throw CancellationException()
                    emit(floatArrayOf(2f, 3f))
                    if (overflow) emit(floatArrayOf(4f))
                }) { it.fill(0f) }
            } catch (_: CancellationException) { check(abort) }
        }
        try {
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            val values = mutableListOf<Float>()
            var fallback = false
            pipe.read("clip", { false }, { emit ->
                fallback = true
                emit(floatArrayOf(1f, 2f))
                emit(if (overflow) floatArrayOf(3f, 4f) else floatArrayOf(3f))
            }) {
                values.addAll(it.toList())
                joined.countDown()
                if (overflow) producer.get(5, TimeUnit.SECONDS)
            }
            producer.get(5, TimeUnit.SECONDS)
            assertEquals(abort || overflow, fallback)
            assertEquals(if (overflow) listOf(1f, 2f, 3f, 4f) else listOf(1f, 2f, 3f), values)
        } finally { executor.shutdownNow() }
    }
}
