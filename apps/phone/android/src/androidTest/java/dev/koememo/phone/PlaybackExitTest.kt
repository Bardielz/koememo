package dev.koememo.phone

import dev.koememo.phone.playback.presentation.BandText
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.playback.domain.AudioTrack
import dev.koememo.phone.playback.domain.SessionPlayback
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.sessions.presentation.PLAY_ON_OPEN
import dev.koememo.phone.sessions.presentation.recordingReaderIntent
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

    @Test fun libraryPlayRequestRunsOnceEvenAfterRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.filesDir, "audio/phone-local").apply { mkdirs() }
        val dir = java.nio.file.Files.createTempDirectory(root.toPath(), "listen-").toFile()
        val wav = wav(12)
        fun View.findTransport(): RecordingPlayer? {
            if (this is RecordingPlayer) return this
            if (this is ViewGroup) for (i in 0 until childCount) {
                getChildAt(i).findTransport()?.let { return it }
            }
            return null
        }
        try {
            // The library discovers by extension. MediaPlayer probes the synthetic WAV header.
            wav.copyTo(File(dir, "test.aac"))
            val intent = context.recordingReaderIntent(dir).setAction(PLAY_ON_OPEN)
            ActivityScenario.launch<TranscriptionActivity>(intent).use { scenario ->
                fun position(): Int {
                    var offset = 0
                    scenario.onActivity { offset = it.window.decorView.findTransport()?.currentOffset ?: 0 }
                    return offset
                }
                fun awaitPlayback() {
                    val deadline = SystemClock.elapsedRealtime() + 5000
                    while (position() < 150 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
                    assertTrue(position() >= 150)
                }
                awaitPlayback()
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                val paused = position()
                SystemClock.sleep(350)
                assertEquals(paused, position())
                scenario.recreate()
                awaitPlayback()
                val restored = position()
                SystemClock.sleep(350)
                assertEquals(restored, position())
            }
        } finally {
            wav.delete()
            dir.deleteRecursively()
        }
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
                val beforeExpansion = position()
                scenario.onActivity {
                    assertTrue(player.updateQueue(SessionPlayback(listOf(AudioTrack(wav, 10000, null),
                        AudioTrack(File(wav.parentFile, "next.wav"), null, null)))))
                }
                SystemClock.sleep(350)
                assertTrue("Loading the rest of the recording must keep playing", position() > beforeExpansion)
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
    @Test fun collapsedPlayerCanPauseWithoutOpeningAndExpandAgain() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val clip = wav(12)
        try {
            ActivityScenario.launch(LibraryActivity::class.java).use { scenario ->
                lateinit var player: RecordingPlayer
                fun control(label: Int): View {
                    val matches = arrayListOf<View>()
                    player.findViewsWithText(matches, player.context.getString(label), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    return matches.single { it.isShown }
                }
                scenario.onActivity {
                    player = RecordingPlayer(it, showSeekBar = false)
                    it.setContentView(player)
                    player.bind(SessionPlayback(listOf(AudioTrack(clip, 12000, null))))
                    player.setCollapsible(true)
                    assertNull(player.preparedFile)
                    assertTrue(control(R.string.play_audio).performClick())
                    assertTrue(control(R.string.collapse_player).performClick())
                    assertTrue(player.isCollapsed)
                }
                var position = 0
                val until = SystemClock.elapsedRealtime() + 5000
                while (position < 100 && SystemClock.elapsedRealtime() < until) {
                    scenario.onActivity { position = player.currentOffset }
                    SystemClock.sleep(30)
                }
                assertTrue(position >= 100)
                scenario.onActivity {
                    assertTrue(control(R.string.pause_playback).performClick())
                    assertEquals(clip, player.preparedFile)
                    position = player.currentOffset
                    val elapsed = arrayListOf<View>()
                    player.findViewsWithText(elapsed, android.text.format.DateUtils.formatElapsedTime(position / 1000L),
                        View.FIND_VIEWS_WITH_TEXT)
                    assertTrue("elapsed time is visible when folded", elapsed.any { it.isShown })
                    assertTrue(player.isCollapsed)
                }
                SystemClock.sleep(250)
                scenario.onActivity {
                    assertEquals(position, player.currentOffset)
                    assertTrue(control(R.string.expand_player).performClick())
                    assertFalse(player.isCollapsed)
                    assertTrue(control(R.string.resume_playback).isEnabled)
                    player.setRecordingBand(true)
                    player.setArtworkWords(BandText(listOf("First")))
                    player.setArtworkWords(BandText(listOf("Revised")))
                    control(R.string.collapse_player).performClick()
                    control(R.string.expand_player).performClick()
                    assertFalse(player.isCollapsed)
                    assertEquals(position, player.currentOffset)
                    assertEquals(clip, player.preparedFile)
                    assertEquals(255, player.background.alpha)
                    player.release()
                }
            }
        } finally { clip.delete() }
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
