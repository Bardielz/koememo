package dev.watchmemory

import dev.watchmemory.recording.application.RecordingPlan
import dev.watchmemory.recording.domain.*
import dev.watchmemory.recording.infrastructure.storage.ClosedSegment
import dev.watchmemory.transfer.LiveAudio
import dev.watchmemory.transfer.LiveAudioSink
import dev.watchmemory.transfer.infrastructure.LiveWatchCursor
import dev.watchmemory.transfer.infrastructure.LiveWatchRun
import dev.koememo.sync.sha256
import java.io.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiveWatchStreamTest {
    @get:Rule val folder = TemporaryFolder()
    @Test fun phoneReceivesGrowingFilesBeforeRotationAndVerifiesBothContainers() {
        for (encoding in listOf(RecordingEncoding.AAC, RecordingEncoding.OPUS)) {
            val config = RecordingConfiguration(RecordingSource.MIC, 16000, encoding, encoding.rates.first(), true)
            val run = LiveWatchRun(RecordingPlan(SessionId("session"), "run-01234567", config), folder.newFolder(), "request")
            val cursor = LiveWatchCursor()
            val phone = folder.newFolder()
            val ext = if (encoding == RecordingEncoding.AAC) "aac" else "ogg"
            val source = File(run.directory, "run-01234567-0001.$ext")
            val target = File(phone, source.name)
            LiveAudioSink(phone) {}.use { sink ->
                fun next(): Int {
                    val bytes = ByteArrayOutputStream()
                    cursor.next(run, DataOutputStream(bytes))
                    val input = DataInputStream(bytes.toByteArray().inputStream())
                    return input.readUnsignedByte().also {
                        when (it) { LiveAudio.DATA -> sink.data(input); LiveAudio.SEAL -> sink.seal(input) }
                    }
                }
                assertEquals(LiveAudio.WAIT, next())
                source.writeBytes(ByteArray(8192) { it.toByte() })
                assertEquals(LiveAudio.DATA, next())
                assertEquals(LiveAudio.WAIT, next())
                assertFalse(target.exists())
                source.appendBytes(ByteArray(40_000) { (it / 2).toByte() })
                run.sealed[source.name] = ClosedSegment(source.name, 0, 0, source.length(), source.sha256(), 0, 1000)
                assertEquals(LiveAudio.DATA, next())
                assertEquals(LiveAudio.DATA, next())
                assertEquals(LiveAudio.SEAL, next())
                assertArrayEquals(source.readBytes(), target.readBytes())
                assertEquals(LiveAudio.WAIT, next())
                run.ended = true
                assertEquals(LiveAudio.END, next())
                sink.finished()
            }
        }
    }
}
