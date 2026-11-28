package dev.koememo.phone.transcription

import dev.koememo.phone.transcription.application.LiveCaptionSession
import dev.koememo.phone.transcription.application.StreamingDecoder
import dev.koememo.phone.transcription.domain.CaptionStatus
import dev.koememo.phone.transcription.domain.LiveCaption
import dev.koememo.phone.transcription.domain.LiveLine
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class LiveCaptionSessionTest {
    @Test fun slowStartupReservesStopAndRecordsUnprocessedTail() {
        val ready = CountDownLatch(1)
        val lines = mutableListOf<LiveLine>()
        var failure: Throwable? = null
        var firstSample = 0f
        val decoder = object : StreamingDecoder {
            override fun accept(pcm: FloatArray) { if (pcm.size == 1) firstSample = pcm[0] }
            override fun text() = "原文"
            override fun endpoint() = false
            override fun drain() = Unit
            override fun finishInput() = Unit
            override fun nextSentence() = Unit
            override fun restart() = Unit
            override fun close() = Unit
        }
        val session = LiveCaptionSession({ check(ready.await(5, TimeUnit.SECONDS)); decoder },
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
        LiveCaptionSession({ error("no recognizer") }, { lines.add(it) }, { states.add(it) }, {}).use {
            it.offer(ByteArray(4), 4)
        }
        assertEquals("error", lines.single().kind)
        assertEquals(CaptionStatus.FAILED, states.last().notice)
    }
}
