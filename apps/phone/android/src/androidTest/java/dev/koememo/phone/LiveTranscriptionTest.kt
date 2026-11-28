package dev.koememo.phone

import android.content.res.Configuration
import android.os.LocaleList
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.AsrFamily
import dev.koememo.phone.transcription.infrastructure.offline.AsrProcessor
import dev.koememo.phone.transcription.domain.*
import dev.koememo.phone.transcription.infrastructure.*
import dev.koememo.phone.transcription.infrastructure.LiveTranscription
import dev.koememo.phone.transcription.presentation.label
import dev.watchmemory.recording.application.*
import dev.watchmemory.recording.domain.*
import dev.watchmemory.recording.infrastructure.android.AndroidDiagnosticClock
import dev.watchmemory.recording.infrastructure.android.AndroidDiagnosticTrace
import dev.watchmemory.recording.infrastructure.audio.AndroidCaptureBackend
import dev.watchmemory.recording.infrastructure.audio.PcmInput
import dev.watchmemory.recording.infrastructure.storage.SegmentWriter
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveTranscriptionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun switchingUiLanguagePreservesRecognizedWords() {
        fun locale(tag: String) = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
            setLocales(LocaleList(Locale.forLanguageTag(tag)))
        })
        val line = LiveLine("sentence", 0, 32000, "周五 review the prototype。")
        val caption = LiveCaption(recent = listOf(line), draft = "OK，好。")
        val zh = locale("zh-Hans")
        val en = locale("en-US")
        assertEquals("边录边转写", zh.getString(R.string.live_switch))
        assertEquals("Live transcription", en.getString(R.string.live_switch))
        assertNotEquals(LiveCaption(notice = CaptionStatus.LISTENING).label(zh),
            LiveCaption(notice = CaptionStatus.LISTENING).label(en))
        assertEquals(line.text, line.label(en))
        assertEquals(caption.label(zh), caption.label(en))
        val gap = LiveLine("gap", 32000, 64000, "")
        assertNotEquals(gap.label(zh), gap.label(en))
    }

    // Supply the model and 16 kHz signed little-endian mono PCM from its public test_wavs.
    @Test fun recordingAndLiveDecoderShareOnePacedInput() {
        val fixture = File(context.cacheDir, "live-validation/speech.pcm")
        assumeTrue(fixture.isFile && LiveModel.installed(context))
        replayCapture(fixture, expectEarlyEndpoint = true)
    }

    @Test fun recordWithQwenCaptions() = replayGguf(AsrFamily.QWEN_SMALL)
    @Test fun recordWithFunCaptions() = replayGguf(AsrFamily.FUN)

    private fun replayGguf(family: AsrFamily) {
        val choice = AsrChoice(family, AsrProcessor.CPU)
        val fixture = File(context.cacheDir, "asr-smoke.pcm")
        assumeTrue(fixture.isFile && LiveAsrEngine.installed(context, choice))
        val prefs = PhoneExperiments.prefs(context)
        val enabled = PhoneExperiments.enabled(context)
        prefs.edit().putBoolean("enabled", true).commit()
        val previous = LiveAsrEngine.selected(context)
        try {
            LiveAsrEngine.select(context, choice)
            replayCapture(fixture, expectEarlyEndpoint = false)
        } finally {
            LiveAsrEngine.select(context, previous)
            prefs.edit().putBoolean("enabled", enabled).commit()
        }
    }

    private fun replayCapture(fixture: File, expectEarlyEndpoint: Boolean) {
        val pcm = fixture.readBytes()
        val dir = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "live-asr-").toFile()
        val updates = CopyOnWriteArrayList<LiveCaption>()
        val started = SystemClock.elapsedRealtime()
        var firstMs = -1L
        var offset = 0
        try {
            LiveTranscription(context, dir) { caption ->
                if (caption.draft.isNotBlank() && firstMs < 0) firstMs = SystemClock.elapsedRealtime() - started
                updates.add(caption)
            }.use { live ->
                val microphone = object : PcmInput {
                    override val sampleRate = LiveTranscription.RATE
                    override val deviceSampleRate = sampleRate
                    override val bufferSizeInFrames = sampleRate
                    override val silenced = false
                    override fun start() = Unit
                    override fun stop() = Unit
                    override fun release() = Unit
                    override fun read(buffer: ByteArray): Int {
                        val count = minOf(buffer.size, pcm.size - offset)
                        pcm.copyInto(buffer, 0, offset, offset + count)
                        offset += count
                        SystemClock.sleep(count * 1000L / (sampleRate * 2))
                        return count
                    }
                }
                val observer = object : CaptureObserver {
                    override fun configured(fields: Map<String, Any>) {}
                    override fun level(db: Double) {}
                    override fun frames(count: Int) {}
                    override fun silenced(value: Boolean) {}
                }
                val config = RecordingConfiguration(RecordingSource.MIC, microphone.sampleRate, RecordingEncoding.AAC, 48000, false)
                val request = CaptureRequest(config, observer, RecordingDiagnostics(false, AndroidDiagnosticClock, AndroidDiagnosticTrace),
                    {}, { offset >= pcm.size })
                SegmentWriter(dir, "run-live") {}.use {
                    AndroidCaptureBackend(openInput = { _, _ -> live.tap(microphone) }).record(request, it)
                }
                if (expectEarlyEndpoint) {
                    assertTrue("No draft while recording", updates.any { it.draft.isNotBlank() })
                    assertTrue("No endpoint during the pause", updates.any { it.last?.kind == "sentence" })
                }
            }
            val lines = CaptionJournal(dir).read()
            assertTrue("No draft decoded", updates.any { it.draft.isNotBlank() })
            assertTrue("Unexpected sentence count or decode gap", lines.size >= (if (expectEarlyEndpoint) 2 else 1) &&
                lines.all { it.kind == "sentence" && it.text.isNotBlank() })
            assertTrue(lines.zipWithNext().all { (a,b) -> a.end <= b.start })
            assertTrue(lines.last().end <= pcm.size / 2)
            assertTrue(dir.listFiles().orEmpty().any { it.extension == "aac" && it.length() > 1000 })
            android.util.Log.i("KoeMemoLiveTest", "firstDraftMs=$firstMs sentences=${lines.size} samples=${offset/2}")
        } finally { dir.deleteRecursively() }
    }
}
