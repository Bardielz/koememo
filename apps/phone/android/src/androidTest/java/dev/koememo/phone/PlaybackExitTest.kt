package dev.koememo.phone

import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.playback.domain.AudioTrack
import dev.koememo.phone.playback.domain.SessionPlayback
import dev.koememo.phone.playback.presentation.RecordingPlayer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class PlaybackExitTest {
    @Test fun leavingThePageStopsSoundAndReturningKeepsThePosition() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val wav = File.createTempFile("playback-exit", ".wav", inst.targetContext.cacheDir)
        val pcmBytes = 16000 * 2 * 10
        val audio = ByteBuffer.allocate(44 + pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        audio.put("RIFF".toByteArray()).putInt(36 + pcmBytes).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(pcmBytes)
        wav.writeBytes(audio.array())
        try {
            ActivityScenario.launch(LibraryActivity::class.java).use { scenario ->
                lateinit var player: RecordingPlayer
                fun position(): Int {
                    var offset = 0
                    inst.runOnMainSync { offset = player.currentOffset }
                    return offset
                }
                scenario.onActivity {
                    player = RecordingPlayer(it)
                    player.bind(SessionPlayback(listOf(AudioTrack(wav, 10000, null))))
                    assertTrue(player.playFrom(wav, 0))
                }
                val timeout = SystemClock.elapsedRealtime() + 5000
                while (position() < 150 && SystemClock.elapsedRealtime() < timeout) SystemClock.sleep(50)
                assertTrue(position() >= 150)
                scenario.moveToState(Lifecycle.State.CREATED)
                val paused = position()
                inst.runOnMainSync { assertFalse(player.playFrom(wav, 0)) }
                SystemClock.sleep(350)
                assertEquals(paused, position())
                scenario.moveToState(Lifecycle.State.RESUMED)
                SystemClock.sleep(350)
                assertEquals(paused, position())
            }
        } finally { wav.delete() }
    }
}
