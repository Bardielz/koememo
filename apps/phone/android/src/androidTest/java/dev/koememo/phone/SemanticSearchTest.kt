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
            } finally { db.writableDatabase.delete("document", "session=?", arrayOf(scope)) }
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
