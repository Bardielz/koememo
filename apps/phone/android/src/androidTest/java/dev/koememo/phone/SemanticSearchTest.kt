package dev.koememo.phone

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.infrastructure.lab.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SemanticSearchTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = "fixture-${UUID.randomUUID()}"
    private val clip = SessionClip(File("sample.aac"), "verified", null, null, false)
    private fun line(start: Int, text: String) =
        TranscriptLine(clip, start, start + 1000, text, null, emptyList(), "", null, null, null)
    private fun vector(d: Int) = ByteBuffer.allocate(768 * 4).order(ByteOrder.LITTLE_ENDIAN)
        .apply { putFloat(d * 4, 1f) }.array()

    @Test fun rankedHitsMatchCurrentEditsAudioAndBackendWithoutRebuildingUnchangedDocuments() {
        val model = TranscriptModel.EMBED1
        val backend = TranscriptBackend.CPU
        val lines = listOf(line(0, "river"), line(2000, "reading"))
        TranscriptIndex(ctx).use { db ->
            try {
                db.build(scope, "asr", model, lines, { vector(if (it.endsWith("river")) 1 else 2) }, {})
                db.build(scope, "asr", model, lines, { error("fresh index should be reused") }, {})
                fun query(current: List<TranscriptLine>, device: TranscriptBackend = backend) =
                    db.search(scope, "asr", model, device, current, " books ", {
                        assertEquals("task: search result | query: books", it)
                        vector(2)
                    }).map { it.line.start }
                assertEquals(listOf(2000, 0), query(lines))
                assertEquals(listOf(0), query(listOf(lines[0], lines[1].copy(edit = "replaced"))))
                assertEquals(emptyList<Int>(), query(lines.map { it.copy(clip = clip.copy(hash = "different")) }))
                assertEquals(emptyList<Int>(), query(lines, TranscriptBackend.HTP))
                var encoded = 0
                val edited = listOf(lines[0], lines[1].copy(edit = "corrected"))
                db.build(scope, "asr", model, edited, { encoded++; assertEquals("title: none | text: corrected", it); vector(2) }, {})
                assertEquals(1, encoded)
                assertEquals(listOf(2000, 0), query(edited))
                val shifted = listOf(line(4000, "river"), line(6000, "corrected"))
                db.build(scope, "asr", model, shifted, { error("only audio offsets changed") }, {})
                assertEquals(listOf(6000, 4000), query(shifted))
                assertTrue(query(edited).isEmpty())
            } finally { db.writableDatabase.delete("document", "session=?", arrayOf(scope)) }
        }
    }

    @Test fun semanticSearchScreenFindsParaphraseAndPlaysVerifiedOriginal() = exerciseSearchScreen(false)
    @Test fun correctedLiveOnlySentenceIsSearchableAndPlayableWithoutAnOfflineCheckpoint() = exerciseSearchScreen(true)

    private fun exerciseSearchScreen(live: Boolean) {
        val model = TranscriptModel.EMBED1
        assumeTrue("Requires imported EmbeddingGemma", model.file(ctx).isFile)
        val inst = InstrumentationRegistry.getInstrumentation()
        val settings = dev.koememo.phone.settings.infrastructure.PhoneExperiments.prefs(ctx)
        val wasEnabled = settings.getBoolean("enabled", false)
        settings.edit().putBoolean("enabled", true).commit()
        val dir = File(ctx.filesDir, if (live) "audio/phone-local/$scope" else "audio/$scope").apply { mkdirs() }
        val audio = File(dir, "test.aac")
        val size = 4 * 32000
        val pcm = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        pcm.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(size).putInt(scope.hashCode())
        audio.writeBytes(pcm.array())
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(pcm.array()).joinToString("") { "%02x".format(it) }
        val engine = dev.koememo.phone.transcription.infrastructure.offline.AsrChoice.legacy.key
        val checkpoint = File(ctx.filesDir, "transcripts/$engine-15s-v1-$digest.json")
        val words = listOf("钢琴演奏安排在音乐会下半场。", "今晚做菜先把番茄切好，再炒鸡蛋。", "登机前记得检查航站楼。")
        val windows = org.json.JSONArray()
        words.forEachIndexed { i, t -> windows.put(org.json.JSONObject().put("text",t).put("start_ms",i*1000).put("end_ms",(i+1)*1000)) }
        checkpoint.parentFile!!.mkdirs()
        val savedWindows = org.json.JSONObject().put("complete", true).put("windows", windows).toString()
        if (!live) checkpoint.writeText(savedWindows)
        else {
            File(dir, dev.koememo.sync.TimelineJournal.FILE).writeText("""
                {"event":"run_started","run":"fixture","wall_ms":1796060000000,"elapsed_ms":1000,"sample_rate":16000}
                {"event":"audio_configuration","audio_boottime_ns":1000000000,"audio_frame_position":0}
                {"event":"segment_closed","run":"fixture","file":"test.aac","sha256":"$digest","playback_start_us":0,"end_pts_us":4000000}
                {"event":"audio_configuration","capture_end_samples":64000}
                {"event":"run_stopped","wall_ms":1796060004000}
            """.trimIndent())
            val journal = dev.koememo.phone.transcription.infrastructure.CaptionJournal(dir)
            words.forEachIndexed { i, text ->
                val start = i * 16000L
                val line = dev.koememo.phone.transcription.domain.LiveLine("sentence", start, start + 16000L,
                    if (i == 1) "这是录制时的误识别。" else text)
                journal.append(line)
                if (i == 1) dev.koememo.phone.transcription.infrastructure.CaptionNotes(dir).update(line, "edit", text)
            }
            journal.append(dev.koememo.phone.transcription.domain.LiveLine("sentence", 160000, 176000, "没有可校验音频"))
            val visible = ctx.searchManuscript(dir, dev.koememo.phone.transcription.infrastructure.offline.AsrChoice.legacy)
            assertEquals(words, visible.lines.map { it.text })
        }
        val activity = inst.startActivitySync(android.content.Intent(ctx, TranscriptLabActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("directory", dir.path).putExtra("engine", engine))
        fun views(v: android.view.View): Sequence<android.view.View> = sequence {
            yield(v)
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
        }
        fun awaitAction(action: (List<android.view.View>) -> Boolean) {
            val end = SystemClock.uptimeMillis() + 15000
            while (SystemClock.uptimeMillis() < end) {
                var done = false
                inst.runOnMainSync { done = action(views(activity.window.decorView).toList()) }
                if (done) return
                SystemClock.sleep(40)
            }
            fail("Timed out waiting for the semantic search screen")
        }
        try {
            awaitAction { views ->
                val submit = views.filterIsInstance<android.widget.Button>().firstOrNull {
                    it.isEnabled && it.text == ctx.getString(R.string.semantic_search, model.title)
                } ?: return@awaitAction false
                views.filterIsInstance<android.widget.EditText>().single().setText("晚饭应该怎么做？")
                submit.performClick()
            }
            awaitAction { views ->
                val passages = views.filterIsInstance<android.widget.Button>().filter { v -> words.any { it in v.text } }
                if (passages.isEmpty()) return@awaitAction false
                assertTrue(passages.first().text.contains(words[1]))
                passages.first().performClick()
            }
            awaitAction { views ->
                val player = views.filterIsInstance<dev.koememo.phone.playback.presentation.RecordingPlayer>().single()
                player.currentFile?.canonicalFile == audio.canonicalFile && player.currentOffset >= 1000
            }
            if (live) {
                val choice = dev.koememo.phone.transcription.infrastructure.offline.AsrChoice.legacy
                val hit = ctx.searchManuscript(dir, choice).sources.single { it.line.text == words[1] }
                checkpoint.writeText(savedWindows)
                val combined = ctx.searchManuscript(dir, choice)
                assertEquals(words, combined.lines.map { it.text })
                assertTrue(combined.sources.single { it.line.text == words[1] }.sameSource(hit))
                dev.koememo.phone.transcription.infrastructure.CaptionNotes(dir).update(
                    dev.koememo.phone.transcription.domain.LiveLine("sentence", 16000, 32000, "这是录制时的误识别。"), "edit", "手工再次修改")
                assertFalse(ctx.searchManuscript(dir, choice).sources.any(hit::sameSource))
            }
        } finally {
            inst.runOnMainSync { activity.finish() }
            settings.edit().putBoolean("enabled", wasEnabled).commit()
            TranscriptIndex(ctx).use { it.writableDatabase.delete("document", "session=?", arrayOf(if (live) "phone-local/$scope" else scope)) }
            checkpoint.delete()
            dir.deleteRecursively()
        }
    }

    @Test fun installedEmbeddingModelsRetrieveParaphrasedSpeechOnCpu() {
        val installed = listOf(TranscriptModel.EMBED1, TranscriptModel.EMBED2).filter { it.file(ctx).isFile }
        assumeTrue("Requires locally imported EmbeddingGemma weights", installed.isNotEmpty())
        val lines = listOf(line(0, "从火车站出来以后，去二号站台换乘开往机场的列车。"),
            line(3000, "晚上做意大利面，可以先把番茄切碎，再放一点罗勒。"),
            line(6000, "音乐会的钢琴独奏安排在下半场，结束后还有弦乐四重奏。"))
        TranscriptIndex(ctx).use { db ->
            try {
                for (model in installed) {
                    TranscriptWorker(ctx, model).use { worker ->
                        worker.initialize()
                        val begin = SystemClock.elapsedRealtime()
                        db.build(scope, "asr", model, lines, worker::run, {})
                        val hits = db.search(scope, "asr", model, TranscriptBackend.CPU, lines, "晚饭怎么做？", worker::run)
                        android.util.Log.i("KoeMemoSearchTest", "${model.name} top=${hits.first().line.start} elapsed_ms=${SystemClock.elapsedRealtime()-begin}")
                        assertEquals(model.name, 3000, hits.first().line.start)
                    }
                }
            } finally { db.writableDatabase.delete("document", "session=?", arrayOf(scope)) }
        }
    }
}
