package dev.koememo.phone

import androidx.test.platform.app.InstrumentationRegistry
import io.github.bardielz.fieldsignalkit.android.playback.PlaybackEngine
import dev.koememo.phone.playback.infrastructure.RecordingDecoder
import dev.koememo.sync.sha256
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Synthetic fixtures: 12 s mono sine, encoded as raw AAC-LC at 16 kHz and as Ogg/Opus. */
class PlaybackCodecTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private fun fixture(extension: String) = File(inst.targetContext.cacheDir, "codec-test.$extension").also {
        assumeTrue("Provide a synthetic 12 s codec-test.$extension in the target cache", it.isFile)
    }

    @Test fun aacCheckpointMatchesSequentialDecodeAtAnUnalignedFrame() {
        val audio = fixture("aac")
        val hash = audio.sha256()
        val origin = ArrayList<Float>()
        RecordingDecoder.read(audio, hash) { samples, _, _ -> samples.forEach(origin::add) }
        val frame = 87_517L
        var first = -1L
        val resumed = ArrayList<Float>()
        RecordingDecoder.read(audio, hash, resumeFrame16k = frame, onStartFrame = { first = it }) { samples, _, _ ->
            samples.forEach(resumed::add)
        }
        assertEquals(frame, first)
        assertEquals(origin.size - first.toInt(), resumed.size)
        val errors = resumed.indices.map { abs(resumed[it] - origin[it + first.toInt()]).toDouble() }
        val peak = errors.max()
        val rms = kotlin.math.sqrt(errors.sumOf { it * it } / errors.size)
        // AAC can synthesize slightly different low-level noise after a decoder restart.
        assertTrue("Peak error $peak, RMS $rms", peak < 0.002 && rms < 0.0002)
    }

    @Test fun oggOpusCanSeekWhilePausedAndResumeFromTheSelectedPosition() {
        val audio = fixture("ogg")
        val ready = CountDownLatch(1)
        val sought = CountDownLatch(1)
        val ended = CountDownLatch(1)
        lateinit var player: PlaybackEngine
        try {
            inst.runOnMainSync {
                player = PlaybackEngine.forFile(inst.targetContext, audio)
                player.onPrepared = { ready.countDown() }
                player.onSeekComplete = { sought.countDown() }
                player.onCompletion = { ended.countDown() }
                player.prepare(audio)
            }
            assertTrue(ready.await(8, TimeUnit.SECONDS))
            inst.runOnMainSync {
                assertTrue(player.duration in 11900..12100)
                player.seekTo(11000)
            }
            assertTrue(sought.await(5, TimeUnit.SECONDS))
            inst.runOnMainSync {
                assertFalse(player.isPlaying)
                assertEquals(11000, player.currentPosition)
                player.start()
            }
            assertTrue(ended.await(5, TimeUnit.SECONDS))
        } finally { inst.runOnMainSync { player.release() } }
    }
}
