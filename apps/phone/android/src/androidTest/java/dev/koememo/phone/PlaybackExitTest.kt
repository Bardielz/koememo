package dev.koememo.phone

import android.os.SystemClock
import android.view.View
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
    private fun wav(seconds: Int): File {
        val inst = InstrumentationRegistry.getInstrumentation()
        val wav = File.createTempFile("playback-exit", ".wav", inst.targetContext.cacheDir)
        val pcmBytes = 16000 * 2 * seconds
        val audio = ByteBuffer.allocate(44 + pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        audio.put("RIFF".toByteArray()).putInt(36 + pcmBytes).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(pcmBytes)
        wav.writeBytes(audio.array())
        return wav
    }

    @Test fun leavingThePageStopsSoundAndReturningKeepsThePosition() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val wav = wav(10)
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
    @Test fun skipButtonsCrossKnownTrackBoundariesAndClampToTheCurrentClipOtherwise() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val first = wav(20)
        val second = wav(20)
        try {
            ActivityScenario.launch(LibraryActivity::class.java).use { scenario ->
                lateinit var player: RecordingPlayer
                fun control(label: Int): View {
                    val matches = arrayListOf<View>()
                    player.findViewsWithText(matches, player.context.getString(label), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    return matches.single()
                }
                fun await(condition: () -> Boolean) {
                    val deadline = SystemClock.elapsedRealtime() + 5000
                    while (SystemClock.elapsedRealtime() < deadline) {
                        var matched = false
                        inst.runOnMainSync { matched = condition() }
                        if (matched) return
                        SystemClock.sleep(50)
                    }
                    fail("Timed out waiting for playback position")
                }
                scenario.onActivity {
                    player = RecordingPlayer(it)
                    player.bind(SessionPlayback(listOf(AudioTrack(first, 20000, null), AudioTrack(second, 20000, null))))
                    assertTrue(control(R.string.skip_forward_15).performClick())
                }
                await { control(R.string.skip_forward_15).isEnabled && player.currentOffset in 14900..15100 }
                inst.runOnMainSync { control(R.string.skip_forward_15).performClick() }
                await { control(R.string.skip_back_15).isEnabled && player.currentFile == second && player.currentOffset in 9900..10100 }
                inst.runOnMainSync { control(R.string.skip_back_15).performClick() }
                await { control(R.string.skip_back_15).isEnabled && player.currentFile == first && player.currentOffset in 14900..15100 }
                inst.runOnMainSync {
                    player.bind(SessionPlayback(listOf(AudioTrack(first, 20000, null), AudioTrack(second, null, null))), first, 17000)
                    assertTrue(control(R.string.skip_forward_15).performClick())
                }
                await { control(R.string.skip_back_15).isEnabled && player.currentFile == first && player.currentOffset >= 19900 }
                inst.runOnMainSync { player.release() }
            }
        } finally {
            first.delete()
            second.delete()
        }
    }

}
