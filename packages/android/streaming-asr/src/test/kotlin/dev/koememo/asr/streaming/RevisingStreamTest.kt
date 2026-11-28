package dev.koememo.asr.streaming

import org.junit.Assert.*
import org.junit.Test

class RevisingStreamTest {
    @Test fun revisesDraftAndFlushesOnceAcrossArbitraryBlocks() {
        val updates = mutableListOf<AsrUpdate>()
        val calls = mutableListOf<Int>()
        RevisingStream({ pcm, _ -> calls.add(pcm.size); "samples=${pcm.size}" }, updates::add, {}).use { stream ->
            repeat(33) { stream.accept(FloatArray(1001) { 0.2f }) }
            assertEquals(1, updates.count { !it.isFinal })
            stream.finish()
            stream.finish()
            assertEquals(listOf(32000, 33033), calls)
            assertEquals(AsrUpdate(0, 33033, "samples=33033", true), updates.last())
            stream.reset()
            stream.accept(FloatArray(10000))
            stream.finish()
            assertEquals(2, calls.size)
        }
    }

    @Test fun silenceAndContinuousSpeechBoundTheUncommittedAudio() {
        val finals = mutableListOf<AsrUpdate>()
        RevisingStream({ pcm, _ -> assertTrue(pcm.size <= 128000); "speech" },
            { if (it.isFinal) finals += it }, {}).use { stream ->
            stream.accept(FloatArray(32000))
            stream.accept(FloatArray(16000) { 0.15f })
            stream.accept(FloatArray(16000))
            stream.accept(FloatArray(144000) { 0.15f })
            stream.finish()
        }
        assertTrue(finals.size >= 3)
        assertTrue(finals.first().startSample > 0)
        assertTrue(finals.zipWithNext().all { (a,b) -> a.endSample <= b.startSample })
        assertEquals(208000L, finals.last().endSample)
    }

    @Test fun decoderTokensAppearBeforeTheWindowCompletesAndPrefixesDoNotFlicker() {
        val updates = mutableListOf<AsrUpdate>()
        RevisingStream({ _, preview ->
            preview("今")
            preview("今天")
            "今天"
        }, updates::add, {}).use { stream ->
            stream.accept(FloatArray(40000) { 0.15f })
            stream.finish()
        }
        assertEquals(listOf("今", "今天"), updates.filterNot { it.isFinal }.map { it.text })
        assertEquals("今天", updates.single { it.isFinal }.text)
    }
}
