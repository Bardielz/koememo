package dev.koememo.phone

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.AtomicFile
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.speakers.domain.SpeakerProfiles
import dev.koememo.phone.speakers.domain.SpeakerTurn
import dev.koememo.phone.speakers.infrastructure.SpeakerStore
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.phone.transcription.infrastructure.CaptionJournal
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptBackend
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptIndex
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptModel
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptWorker
import dev.koememo.phone.transcription.infrastructure.lab.embeddingVector
import dev.koememo.phone.transcription.infrastructure.lab.stableDigest
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.writeJson
import dev.koememo.phone.transcription.presentation.reading.ParagraphRail
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TranscriptReadingTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private fun views(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
    }

    @Test fun onDeviceSentenceBoundariesPreserveAQuotedCrossWindowSentence() {
        val clip = SessionClip(File("window.aac"), "hash", null, null, false)
        val first = TranscriptLine(clip, 0, 15000, "甲".repeat(400), null, listOf(1), "甲", null, null, null)
        val second = first.copy(start = 15000, end = 30000, original = "说完了。”下一句。")
        val paragraphs = dev.koememo.phone.transcription.domain.transcriptParagraphs(listOf(first, second))
        assertEquals(listOf(first.text + "说完了。”", "下一句。"), paragraphs.map { it.joinToString("") { part -> part.text } })
        assertSame(second, paragraphs.first().last().line)
        assertSame(second, paragraphs.last().first().line)
    }

    @Test fun recordingTimeCaptionsOpenInTheTranscriptReaderWithoutAnOfflineResult() {
        val audio = File(ctx.filesDir, "audio/${dev.koememo.phone.sessions.domain.PHONE_SOURCE}").apply { mkdirs() }
        val dir = Files.createTempDirectory(audio.toPath(), "captions").toFile()
        CaptionJournal(dir).append(LiveLine("sentence", 0, 16000, "A recorded sentence"))
        CaptionJournal(dir).append(LiveLine("gap", 16000, 32000, ""))
        val library = inst.startActivitySync(Intent(ctx, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("segments", dir.path))
        val monitor = inst.addMonitor(TranscriptionActivity::class.java.name, null, false)
        var reader: android.app.Activity? = null
        try {
            inst.runOnMainSync {
                views(library.window.decorView).filterIsInstance<android.widget.Button>()
                    .single { it.text == ctx.getString(R.string.transcript) }.performClick()
            }
            val activity = requireNotNull(inst.waitForMonitorWithTimeout(monitor, 5000))
            reader = activity
            val root = activity.window.decorView
            lateinit var list: ListView
            inst.runOnMainSync { list = views(root).filterIsInstance<ListView>().single() }
            for (i in 0 until 100) {
                var loaded = false
                inst.runOnMainSync { loaded = list.count == 2 }
                if (loaded) break
                SystemClock.sleep(50)
            }
            inst.runOnMainSync {
                assertEquals(2, list.count)
                assertEquals("gap", (list.adapter.getItem(1) as LiveLine).kind)
                views(root).filterIsInstance<EditText>().single().setText("recorded")
                assertEquals(1, list.count)
                assertEquals("A recorded sentence", (list.adapter.getItem(0) as LiveLine).text)
                assertFalse(views(root).filterIsInstance<android.widget.Button>().any {
                    it.isShown && it.text == ctx.getString(R.string.read_offline_text)
                })
            }
        } finally {
            inst.removeMonitor(monitor)
            inst.runOnMainSync { reader?.finish(); library.finish() }
            dir.deleteRecursively()
        }
    }

    @Test fun railNavigatesAndFiltersSpeakerParagraphs() {
        val audio = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(audio.toPath(), "rail").toFile()
        val file = File(dir, "fixture.aac").apply { writeText(dir.name) }
        val clip = loadAudioSession(dir).clips.single()
        val choice = AsrChoice.legacy
        CaptionJournal(dir).append(LiveLine("sentence", 0, 16000, "Original live words"))
        val windows = JSONArray()
        val turns = ArrayList<SpeakerTurn>()
        repeat(40) { i ->
            val row = JSONObject().put("start_ms", i * 15000).put("text", "段落 $i 原音")
            // Older checkpoints may only record the start of a 15-second window.
            if (i > 0) row.put("end_ms", (i + 1) * 15000)
            windows.put(row)
            turns.add(SpeakerTurn(i * 15000, (i + 1) * 15000, 1 + i % 2))
        }
        val checkpoint = File(ctx.filesDir, "transcripts/${choice.key}-15s-v1-${clip.hash}.json")
        writeJson(AtomicFile(checkpoint), JSONObject().put("windows", windows))
        val store = SpeakerStore(ctx, dir)
        store.save(store.analysis(), clip, turns, SpeakerProfiles(mutableListOf()))
        store.rename(1,"甲"); store.rename(2,"乙")
        val settings = ctx.getSharedPreferences("asr-model", 0)
        val previous = settings.getString("selected", null)
        settings.edit().putString("selected", choice.key).commit()
        val reading = ctx.getSharedPreferences("transcript-reading", 0)
        val previousSide = reading.getBoolean("rail_right", false)
        reading.edit().putBoolean("rail_right", false).commit()
        val activity = inst.startActivitySync(Intent(ctx, TranscriptionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("path", dir.path))
        try {
            val root = activity.window.decorView
            lateinit var list: ListView
            for (i in 0 until 100) {
                var ready = false
                inst.runOnMainSync { list = views(root).filterIsInstance<ListView>().first(); ready = list.count == 40 }
                if (ready) break
                SystemClock.sleep(50)
            }
            inst.runOnMainSync {
                assertEquals(40, list.count)
                fun switch(label: Int) = views(root).filterIsInstance<android.widget.Button>()
                    .single { it.isShown && it.text == ctx.getString(label) }.performClick()
                switch(R.string.read_recorded_captions)
                assertEquals("Original live words", (list.adapter.getItem(0) as LiveLine).text)
                switch(R.string.read_offline_text)
                assertEquals(40, list.count)
            }
            inst.waitForIdleSync()
            inst.runOnMainSync {
                fun tint(i: Int) = (list.getChildAt(i).background as android.graphics.drawable.ColorDrawable).color
                assertNotEquals(tint(0), tint(1))
                assertEquals(tint(0), tint(2))
                val rail = views(root).filterIsInstance<ParagraphRail>().single()
                assertEquals(View.VISIBLE, rail.visibility)
                assertTrue(rail.performAccessibilityAction(android.R.id.accessibilityActionSetProgress, Bundle().apply {
                    putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 20f)
                }))
            }
            inst.waitForIdleSync()
            inst.runOnMainSync {
                assertEquals(19, list.firstVisiblePosition)
                assertTrue((list.getChildAt(0) as TextView).text.startsWith("乙"))
                val toolbar = views(root).filterIsInstance<com.google.android.material.appbar.MaterialToolbar>().first()
                toolbar.showOverflowMenu()
            }
            clickAccessibleText("段落导航位置")
            clickAccessibleText("右侧")
            inst.waitForIdleSync()
            inst.runOnMainSync {
                val rail = views(root).filterIsInstance<ParagraphRail>().single()
                assertTrue(rail.left >= list.right)
                assertEquals(19, list.firstVisiblePosition)
                assertTrue(reading.getBoolean("rail_right", false))
                views(root).filterIsInstance<EditText>().first().setText("段落 19 ")
                assertEquals(1, list.count)
                assertEquals(View.GONE, views(root).filterIsInstance<ParagraphRail>().single().visibility)
            }
        } finally {
            inst.runOnMainSync { activity.finish() }
            settings.edit().putString("selected", previous).commit()
            reading.edit().putBoolean("rail_right", previousSide).commit()
            checkpoint.delete(); dir.deleteRecursively()
        }
    }

    private fun clickAccessibleText(text: String) {
        repeat(75) {
            var node = inst.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(text)?.firstOrNull { it.text?.toString() == text }
            while (node != null && !node.isClickable) node = node.parent
            if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            SystemClock.sleep(60)
        }
        fail("找不到 $text")
    }

    @Test fun importedEncodersRankRelatedTextOnAndroid() {
        val encoders = listOf(TranscriptModel.EMBED1, TranscriptModel.EMBED2)
        org.junit.Assume.assumeTrue(encoders.all { it.file(ctx).isFile })
        for (encoder in encoders) TranscriptWorker(ctx, encoder).use { worker ->
            fun vector(text: String) = embeddingVector(worker.run(text))
            val q = vector("task: search result | query: 酒店怎么连接 Wi-Fi")
            fun score(document: String): Double {
                val v = vector("title: none | text: $document")
                return q.indices.sumOf { q[it].toDouble() * v[it] }
            }
            assertTrue(score("酒店的无线网络可以调试手表") > score("今天晚餐是番茄炒蛋"))
        }
    }

    @Test fun indexSeparatesModelsAndRollsBackFailedRefresh() {
        val scope = java.util.UUID.randomUUID().toString()
        val clip = SessionClip(File("source.ogg"), "sourcehash", null, null, false)
        val line = TranscriptLine(clip, 0, 15000, "原话", null, listOf(1), "甲", null, null, null)
        val unit = ByteBuffer.allocate(3072).order(ByteOrder.LITTLE_ENDIAN).putFloat(1f).array()
        TranscriptIndex(ctx).use { store ->
            val db = store.writableDatabase
            fun hashes() = db.rawQuery("SELECT text_sha FROM document WHERE session=?", arrayOf(scope)).use { c ->
                buildList { while (c.moveToNext()) add(c.getString(0)) }
            }
            try {
                for (model in listOf(TranscriptModel.EMBED1, TranscriptModel.EMBED2)) {
                    store.build(scope, "asr", model, listOf(line), { unit }, {})
                    store.build(scope, "asr", model, listOf(line), { error("重复计算") }, {})
                }
                assertEquals(listOf(stableDigest("原话"),stableDigest("原话")), hashes())
                val edited = line.copy(edit="修改")
                try {
                    store.build(scope, "asr", TranscriptModel.EMBED2, listOf(edited, line.copy(start=15000)),
                        { if (it.endsWith("修改")) unit else error("中断") }, {})
                    fail("应该回滚")
                } catch (_: IllegalStateException) {}
                assertTrue(hashes().all { it == stableDigest("原话") })
                store.build(scope, "asr", TranscriptModel.EMBED2, listOf(edited), { unit }, {})
                assertEquals(setOf(stableDigest("原话"),stableDigest("修改")), hashes().toSet())
                store.build(scope, "asr", TranscriptModel.EMBED2, listOf(line), { unit }, {}, TranscriptBackend.HTP)
                assertEquals(3, hashes().size)
                store.build(scope, "asr", TranscriptModel.EMBED2, emptyList(), { error("未使用") }, {}, TranscriptBackend.HTP)
                assertEquals(2, hashes().size)
            } finally { db.delete("document","session=?",arrayOf(scope)) }
        }
    }
}
