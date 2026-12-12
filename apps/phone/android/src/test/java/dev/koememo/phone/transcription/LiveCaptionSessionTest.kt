package dev.koememo.phone.transcription

import dev.koememo.phone.transcription.application.LiveCaptionSession
import dev.koememo.phone.transcription.application.StreamingDecoder
import dev.koememo.phone.transcription.application.OnlineCaptionStream
import dev.koememo.phone.transcription.domain.CaptionStatus
import dev.koememo.phone.transcription.domain.LiveCaption
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.asr.streaming.AsrUpdate
import dev.koememo.asr.streaming.PcmTranscriptStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class LiveCaptionSessionTest {
    @Test(timeout = 6000) fun timeoutDetachesLateFinalAndReleasesOnlyOnOwnerThread() {
        for (phase in listOf("open", "accept", "finish")) {
            val blocked = CountDownLatch(1)
            val release = CountDownLatch(1)
            val closed = CountDownLatch(1)
            val lines = mutableListOf<LiveLine>()
            fun block(at: String) {
                if (phase == at) {
                    blocked.countDown()
                    release.await(4, TimeUnit.SECONDS)
                }
            }
            val session = LiveCaptionSession({ emit ->
                block("open")
                object : PcmTranscriptStream {
                    override fun accept(pcm: FloatArray) { block("accept") }
                    override fun reset() = Unit
                    override fun finish() {
                        block("finish")
                        emit(AsrUpdate(0, 160, "late", true))
                    }
                    override fun close() {
                        emit(AsrUpdate(0, 160, "after close", true))
                        closed.countDown()
                    }
                }
            }, lines::add, {}, {}, drainMs = 25)
            try {
                session.offer(ByteArray(320), 320)
                session.finishInput()
                assertTrue(blocked.await(1, TimeUnit.SECONDS))
                session.close()
                assertEquals(1L, closed.count)
            } finally { release.countDown() }
            assertTrue(closed.await(1, TimeUnit.SECONDS))
            session.close()
            assertEquals(listOf(LiveLine("gap", 0, 160, "")), lines)
        }
    }

    @Test fun slowStartupReservesStopAndRecordsUnprocessedTail() {
        val ready = CountDownLatch(1)
        val lines = mutableListOf<LiveLine>()
        var failure: Throwable? = null
        var firstSample = 0f
        val decoder = object : StreamingDecoder {
            override fun accept(pcm: FloatArray) { if (pcm.size == 1) firstSample = pcm[0] }
            override fun text() = "原文"
            override fun endpoint() = false
            override fun drain() = true
            override fun finishInput() = Unit
            override fun nextSentence() = Unit
            override fun restart() = Unit
            override fun close() = Unit
        }
        val session = LiveCaptionSession({ check(ready.await(5, TimeUnit.SECONDS)); OnlineCaptionStream(decoder, it) },
            { lines.add(it) }, {}, { failure = it })
        val buffer = byteArrayOf(0, 64)
        repeat(70) { session.offer(buffer, 2) }
        buffer.fill(0)
        ready.countDown()
        session.close()
        assertNull(failure)
        assertEquals(0.5f, firstSample, 0f)
        assertEquals(listOf(LiveLine("sentence", 0, 64, "原文"), LiveLine("gap", 64, 70, "")), lines)
    }

    @Test fun failedModelClosesWithoutBlockingCapture() {
        val lines = mutableListOf<LiveLine>()
        val states = mutableListOf<LiveCaption>()
        val failed = CountDownLatch(1)
        val session = LiveCaptionSession({ error("no recognizer") }, lines::add, states::add, { failed.countDown() })
        session.use {
            assertTrue(failed.await(3, TimeUnit.SECONDS))
            it.offer(ByteArray(3200), 3200)
        }
        session.close()
        assertEquals(listOf(LiveLine("error", 0, 0, ""), LiveLine("gap", 0, 1600, "")), lines)
        assertEquals(CaptionStatus.FAILED, states.last().notice)
    }

    @Test fun shortTailUsesOnlyValidSamplesAndIdleDecoderSkipsDraftRead() {
        val firstConsumed = CountDownLatch(1)
        val sizes = mutableListOf<Int>()
        val lines = mutableListOf<LiveLine>()
        var resultReads = 0
        val decoder = object : StreamingDecoder {
            override fun accept(pcm: FloatArray) { sizes.add(pcm.size); firstConsumed.countDown() }
            override fun text(): String { resultReads++; return "原文" }
            override fun endpoint() = false
            override fun drain() = false
            override fun finishInput() = Unit
            override fun nextSentence() = Unit
            override fun restart() = Unit
            override fun close() = Unit
        }
        LiveCaptionSession({ OnlineCaptionStream(decoder, it) }, { lines.add(it) }, {}, { throw AssertionError(it) }).use { session ->
            val buffer = ByteArray(256)
            session.offer(buffer, buffer.size)
            assertTrue(firstConsumed.await(5, TimeUnit.SECONDS))
            session.offer(buffer, 6)
        }
        assertEquals(listOf(128, 3, LiveCaptionSession.RATE * 6 / 10), sizes)
        assertEquals(1, resultReads)
        assertEquals(listOf(LiveLine("sentence", 0, 131, "原文")), lines)
    }

    @Test fun decoderFailureKeepsFinalTextAndMarksUnfinishedDraftThroughStop() {
        val failed = CountDownLatch(1)
        val lines = mutableListOf<LiveLine>()
        val session = LiveCaptionSession({ emit ->
            object : PcmTranscriptStream {
                var blocks = 0
                override fun accept(pcm: FloatArray) {
                    if (++blocks == 1) {
                        emit(AsrUpdate(0, 80, "first", true))
                        emit(AsrUpdate(80, 160, "unfinished", false))
                    } else error("decoder stopped")
                }
                override fun finish() = Unit
                override fun reset() = Unit
                override fun close() = Unit
            }
        }, lines::add, {}, { failed.countDown() })
        session.use {
            repeat(2) { session.offer(ByteArray(320), 320) }
            assertTrue(failed.await(3, TimeUnit.SECONDS))
            session.offer(ByteArray(320), 320)
        }
        assertEquals(LiveLine("sentence", 0, 80, "first"), lines.first())
        assertEquals(LiveLine("gap", 80, 480, ""), lines.last())
    }
}
