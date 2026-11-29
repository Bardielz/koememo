package dev.koememo.phone

import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.sync.PlaybackSpan
import dev.koememo.sync.RunTimeline
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.transcription.infrastructure.offline.*
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ContinuousFileTest {
    @Test fun legacyPartialKeepsItsTextAndOriginalTimeOffsets() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(ctx.cacheDir, "stream-validation.aac")
        assumeTrue(fixture.isFile)
        val root = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "legacy-stream").toFile()
        try {
            fixture.copyTo(File(dir, "part.aac"))
            val clip = loadAudioSession(dir).clips.single()
            val doc = LocalTranscription(ctx, clip)
            val old = doc.snapshot()
            assumeTrue(old.getJSONArray("windows").length() == 0)
            val path = File(ctx.filesDir, "transcripts/${AsrChoice.legacy.key}-15s-v1-${clip.hash}.json")
            assumeTrue(!path.exists())
            try {
                old.getJSONArray("windows").put(JSONObject().put("start_ms",0).put("end_ms",15000).put("text","old text"))
                writeJson(android.util.AtomicFile(path),old)
                val engine = object : PhoneRecognizer {
                    override fun transcribe(samples: FloatArray, rate: Int) = "fresh"
                    override fun close() {}
                }
                doc.run(doc.snapshot(),engine,{false}) {}
                val completed = doc.snapshot()
                assertTrue(completed.getBoolean("complete"))
                val rows = completed.getJSONArray("windows")
                assertEquals("old text",rows.getJSONObject(0).getString("text"))
                assertEquals(15000,rows.getJSONObject(1).getInt("start_ms"))
                assertEquals("fresh",rows.getJSONObject(1).getString("text"))
            } finally { path.delete() }
        } finally { dir.deleteRecursively() }
    }

    @Test fun nextFileReplaysOnlyVerifiedLookbackOnItsOwnClock() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(ctx.cacheDir, "stream-validation.aac")
        assumeTrue(fixture.isFile)
        val dir = Files.createTempDirectory(ctx.cacheDir.toPath(), "file-seam").toFile()
        try {
            fixture.copyTo(File(dir, "a.aac"))
            fixture.copyTo(File(dir, "b.aac"))
            val clips = loadAudioSession(dir).clips
            val engine = object : PhoneRecognizer {
                override fun transcribe(samples: FloatArray, rate: Int) = "spoken phrase"
                override fun close() {}
            }
            fun read(clip: SessionClip, prefix: AcousticContext?): Pair<JSONObject, AcousticContext?> {
                val rows = JSONArray()
                val data = JSONObject().put("windows", rows)
                val context = transcribeFile(clip, data, false, engine, { false }, prefix) { u ->
                    rows.put(JSONObject().put("text", u.text).put("start_frame", u.startSample)
                        .put("end_frame", u.endSample).put("carry_frames", u.carrySamples))
                }
                return data to context
            }
            val (first, memory) = read(clips[0], null)
            val carry = requireNotNull(memory)
            val restored = requireNotNull(savedContext(clips[0], first, false) { false })
            assertArrayEquals(carry.samples, restored.samples, 0f)
            val next = read(clips[1], carry).first
            assertEquals(next.toString(), read(clips[1], restored).first.toString())
            assertEquals(0L, next.getJSONArray("windows").getJSONObject(0).getLong("start_frame"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun onlyContinuousVerifiedFilesShareAcousticContext() {
        val run = RunTimeline(16000, 0, 0)
        fun clip(name: String, from: Long, until: Long): SessionClip {
            val span = PlaybackSpan(name, from, until, name)
            run.spans.add(span)
            return SessionClip(File(name), name, run, span, false)
        }
        val first = clip("a", 0, 1_000_000)
        val second = clip("b", 1_000_000, 2_000_000)
        val missing = clip("d", 3_000_000, 4_000_000)
        assertTrue(contiguousFiles(first, second))
        assertFalse(contiguousFiles(first, missing))
        assertFalse(contiguousFiles(first, second.copy(hashMismatch = true)))
        assertFalse(contiguousFiles(first, second.copy(run = RunTimeline(16000, 0, 0))))
        run.gate("pause", 16000, 0, 0)
        run.gate("resume", 32000, 16000, 0)
        assertEquals(listOf(1_000_000L), run.discontinuitiesUs())
        assertFalse(contiguousFiles(first, second))
    }

    @Test fun realSpeechSurvivesAnInterruptedFileStream() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val fixture = File(ctx.cacheDir, "stream-validation.aac")
        val choice = AsrChoice.from(InstrumentationRegistry.getArguments().getString("engine"))
        assumeTrue(fixture.isFile && choice.family.directory(ctx).isDirectory)
        val dir = Files.createTempDirectory(ctx.cacheDir.toPath(), "continuous").toFile()
        try {
            fixture.copyTo(File(dir, "part.aac"))
            val clip = loadAudioSession(dir).clips.single()
            fun empty() = JSONObject().put("windows", JSONArray())
            fun run(data: JSONObject, interrupt: Boolean = false) {
                val rows = data.getJSONArray("windows")
                openRecognizer(ctx, choice).use { engine ->
                    transcribeFile(clip, data, false, engine, { interrupt && rows.length() > 0 }, null) { u ->
                        rows.put(JSONObject().put("text",u.text).put("start_frame",u.startSample)
                            .put("end_frame",u.endSample).put("carry_frames",u.carrySamples))
                    }
                }
            }
            val reference = empty()
            run(reference)
            val partial = empty()
            assertThrows(CancellationException::class.java) { run(partial,true) }
            val resumed = JSONObject(partial.toString())
            run(resumed)
            assertEquals(reference.toString(),resumed.toString())
            val rows = resumed.getJSONArray("windows")
            assertTrue(rows.length() >= 2)
            assertTrue(rows.getJSONObject(rows.length()-1).getLong("end_frame") > 16_000 * 20)
            assertTrue((0 until rows.length()).any { rows.getJSONObject(it).getString("text").isNotBlank() })
            if (InstrumentationRegistry.getArguments().getString("exportPublicFixtureResult") == "true") {
                File(ctx.cacheDir, "stream-validation-result.json").writeText(resumed.toString())
                // Public English fixture repeats this phrase three times across model boundaries.
                val transcript = (0 until rows.length()).joinToString(" ") { rows.getJSONObject(it).getString("text") }
                assertEquals(3, Regex("communication channels", RegexOption.IGNORE_CASE).findAll(transcript).count())
            }
        } finally { dir.deleteRecursively() }
    }
}
