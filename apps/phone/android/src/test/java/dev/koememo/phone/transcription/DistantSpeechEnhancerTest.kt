package dev.koememo.phone.transcription

import dev.koememo.phone.transcription.domain.DistantSpeechEnhancer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class DistantSpeechEnhancerTest {
    @Test fun attenuatesRumbleAndLiftsQuietModulatedSpeechBand() {
        val rate = 16000
        val signal = FloatArray(3 * rate) { i ->
            val t = i.toDouble() / rate
            val voice = if (t > 1 && i % (rate / 2) < rate / 4) 0.012 * sin(2 * PI * 1050 * t) else 0.0
            (voice + 0.045 * sin(2 * PI * 45 * t)).toFloat()
        }
        val wet = signal.copyOf().also { DistantSpeechEnhancer(rate).process(it) }
        fun amplitude(x: FloatArray, hz: Int): Double {
            var real = 0.0
            var imag = 0.0
            for (i in 33600 until 35200) {
                val phase = 2 * PI * hz * i / rate
                real += x[i] * cos(phase)
                imag += x[i] * sin(phase)
            }
            return hypot(real, imag)
        }
        assertTrue(amplitude(wet, 45) < amplitude(signal, 45) * 0.5)
        assertTrue(amplitude(wet, 1050) > amplitude(signal, 1050) * 1.4)
    }

    @Test fun quietStaysQuietAndArbitraryStreamingBlocksMatchOffline() {
        for (rate in listOf(8000, 16000, 44100, 48000, 96000)) {
            val filter = DistantSpeechEnhancer(rate)
            val silence = FloatArray(rate / 2)
            filter.process(silence)
            assertTrue(silence.all { it == 0f })
            val input = FloatArray(rate / 3) { i -> if (i % 197 < 80) 1f else -1f }
            val whole = input.copyOf().also { DistantSpeechEnhancer(rate).process(it) }
            val chunked = input.copyOf()
            val streaming = DistantSpeechEnhancer(rate)
            for (start in input.indices step 73) {
                val block = input.copyOfRange(start, minOf(start + 73, input.size))
                streaming.process(block)
                block.copyInto(chunked, start)
            }
            assertArrayEquals(whole, chunked, 0f)
            assertTrue(whole.all { it.isFinite() && abs(it) <= 1 })
        }
    }
}
