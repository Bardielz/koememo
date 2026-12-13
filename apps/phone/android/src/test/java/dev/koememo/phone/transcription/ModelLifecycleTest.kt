package dev.koememo.phone.transcription

import dev.koememo.phone.transcription.domain.reviewWindow
import dev.koememo.phone.transcription.infrastructure.WarmModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ModelLifecycleTest {
    private class Engine(val cancelled: () -> Boolean) : AutoCloseable {
        val released = CountDownLatch(1)
        var closes = 0
        override fun close() { closes++; released.countDown() }
    }

    @Test fun reviewAndSummaryCanReuseWithoutKeepingOldCancellation() {
        val pool = WarmModel<Engine>(5000)
        var stopped = false
        val first = pool.Lease("base/cpu", { stopped }, ::Engine)
        val engine = first.useModel { value, warm -> assertFalse(warm); value }
        first.close()
        stopped = true
        val next = pool.Lease("base/cpu", { false }, ::Engine)
        next.useModel { value, warm ->
            assertTrue(warm)
            assertSame(engine, value)
            assertFalse(value.cancelled())
            pool.clear()
            assertEquals(0, value.closes)
        }
        next.close()
        pool.clear()
        assertEquals(1, engine.closes)
    }

    @Test fun differentBackendAndErrorsDiscardWeights() {
        val pool = WarmModel<Engine>(5000)
        val first = pool.Lease("cpu", { false }, ::Engine)
        val cpu = first.useModel { value, _ -> value }
        first.close()
        val second = pool.Lease("htp", { false }, ::Engine)
        val htp = second.useModel { value, warm -> assertFalse(warm); value }
        assertEquals(1, cpu.closes)
        assertThrows(IllegalStateException::class.java) { second.useModel { _, _ -> error("failed") } }
        second.close()
        assertEquals(1, htp.closes)
    }

    @Test fun cancellationDuringInferenceNeverReturnsWorkerToIdleSlot() {
        val pool = WarmModel<Engine>(5000)
        val lease = pool.Lease("cpu", { false }, ::Engine)
        lease.useModel { value, _ ->
            lease.close()
            assertTrue(value.cancelled())
            assertEquals(1, value.closes)
        }
        lease.close()
        pool.Lease("cpu", { false }, ::Engine).use { next ->
            next.useModel { _, warm -> assertFalse(warm) }
        }
        pool.clear()
    }

    @Test fun idleModelExpires() {
        val pool = WarmModel<Engine>(30)
        val lease = pool.Lease("cpu", { false }, ::Engine)
        val engine = lease.useModel { value, _ -> value }
        lease.close()
        assertTrue(engine.released.await(3, TimeUnit.SECONDS))
        assertEquals(1, engine.closes)
    }

    @Test fun oneEditInThousandLinesOnlyInvalidatesItsContext() {
        val text = MutableList(1000) { "第${it}句" }
        fun keys(context: Boolean) = text.indices.map { i ->
            reviewWindow(text[i], text.subList(maxOf(i - 3, 0), i),
                text.subList(i + 1, minOf(i + 4, text.size)), context)
        }
        val before = keys(true)
        val single = keys(false)
        text[500] = "三色价签"
        val after = keys(true)
        val standalone = keys(false)
        assertEquals((497..503).toList(), text.indices.filter { before[it] != after[it] })
        assertEquals(listOf(500), text.indices.filter { single[it] != standalone[it] })
        text.add("补充一句")
        val appended = keys(true)
        assertEquals((997..999).toList(), after.indices.filter { after[it] != appended[it] })
    }
}
