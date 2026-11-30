package dev.koememo.phone

import android.content.Intent
import android.app.Activity
import android.app.Instrumentation
import android.provider.CalendarContract
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.view.menu.MenuBuilder
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.appbar.MaterialToolbar
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.transcription.domain.*
import dev.koememo.phone.transcription.infrastructure.ActionItemStore
import dev.koememo.phone.transcription.infrastructure.CaptionJournal
import dev.koememo.sync.TimelineJournal
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SessionActionItemTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext

    @Test fun offlineEvidenceKeepsWordTimeAndOnlyConfirmedSpeakers() {
        val clip = SessionClip(File("part.aac"), "hash", null, null, false)
        val prefix = "已经结束了。"
        val promise = "我周五发你报价。"
        val text = prefix + promise
        val line = TranscriptLine(clip, 100, 6000, text, null, listOf(1, 2), "甲 / 乙", null, null, null,
            alignedWords = listOf(AlignedWord(prefix.length, text.length, 3200, 5400, null)))
        fun items(l: TranscriptLine) = SessionCommitments.extract(listOf(ManuscriptRow.Paragraph(listOf(ReadingPart(l, l.text)))))
        val candidate = items(line).single()
        assertEquals(promise, candidate.source.quote)
        assertEquals(3200, candidate.source.offsetMs)
        assertEquals("周五", candidate.due)
        assertEquals("", candidate.owner)
        assertTrue(items(line.copy(original = "我周五发你报价吗？")).isEmpty())
        assertTrue(items(line.copy(original = "I will not send the quote.")).isEmpty())
        val english = items(line.copy(original = "I will send the quote.", alignedWords = emptyList(), speakers = listOf(1),
            intervalSpeakerId = 1, speaker = "Alex")).single()
        assertEquals("", english.due)
        assertEquals("Alex", english.owner)
        assertEquals(100, english.source.offsetMs)
    }

    private fun tree(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(tree(view.getChildAt(i)))
    }

    private fun waitUi(f: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 7000
        while (SystemClock.elapsedRealtime() < end) {
            var done = false
            inst.runOnMainSync { done = f() }
            if (done) return
            SystemClock.sleep(50)
        }
        fail("Timed out waiting for the action-item UI")
    }

    @Test fun confirmedCaptionSurvivesReopenAndPlaysItsVerifiedSource() {
        val root = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "commitment-test-").toFile()
        val file = File(dir, "sample.aac")
        val quote = "我周五发你报价。"
        // 200 silent AAC frames at 16 kHz: 12.8 seconds of valid, synthetic audio.
        val frame = intArrayOf(255,249,96,96,1,96,0,0,208,0,7).map { it.toByte() }.toByteArray()
        file.outputStream().use { output -> repeat(200) { output.write(frame) } }
        val clip = loadAudioSession(dir).clips.single()
        File(dir, TimelineJournal.FILE).writeText(listOf(
            JSONObject().put("event","run_started").put("sample_rate",16000).put("wall_ms",10000)
                .put("elapsed_ms",0).put("run","test"),
            JSONObject().put("event","segment_closed").put("run","test").put("file",file.name)
                .put("sha256",clip.hash).put("playback_start_us",0).put("end_pts_us",12_800_000)
        ).joinToString("\n"))
        CaptionJournal(dir).append(LiveLine("sentence", 64000, 96000, quote))
        val activity = inst.startActivitySync(Intent(ctx, TranscriptionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("path", dir.path))
        fun dialogViews() = WindowInspector.getGlobalWindowViews().asSequence().filter { it !== activity.window.decorView }
            .flatMap(::tree)
        fun selectRow() = waitUi {
            val list = dialogViews().filterIsInstance<ListView>().firstOrNull { it.count == 1 && it.childCount == 1 }
            list != null && list.performItemClick(list.getChildAt(0), 0, list.getItemIdAtPosition(0))
        }
        fun button(id: Int) = dialogViews().filterIsInstance<TextView>().firstOrNull { it.text == ctx.getText(id) }
        try {
            waitUi {
                val menu = tree(activity.window.decorView).filterIsInstance<MaterialToolbar>().single().menu as MenuBuilder
                val item = (0 until menu.size()).map(menu::getItem).single { it.title == ctx.getText(R.string.action_items) }
                item.isEnabled && menu.performItemAction(item, 0)
            }
            selectRow()
            waitUi {
                val fields = dialogViews().filterIsInstance<EditText>().toList()
                if (fields.size != 3) return@waitUi false
                assertEquals("周五", fields[2].text.toString())
                fields[1].setText("Alex")
                button(R.string.action_item_confirm)?.performClick() == true
            }
            selectRow()
            assertEquals(4000, ActionItemStore(dir).list(emptyList()).single().source.offsetMs)
            waitUi { button(R.string.action_item_play)?.performClick() == true }
            waitUi {
                val player = tree(activity.window.decorView).filterIsInstance<RecordingPlayer>().single()
                player.currentFile?.canonicalFile == file.canonicalFile && player.currentOffset in 4050..6000
            }
            var calendarIntent: Intent? = null
            val calendar = object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                    if (intent.action != Intent.ACTION_INSERT) return null
                    calendarIntent = intent
                    return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                }
            }
            inst.addMonitor(calendar)
            try {
                waitUi { button(R.string.action_item_calendar)?.performClick() == true }
                assertEquals(CalendarContract.Events.CONTENT_URI, calendarIntent?.data)
                assertEquals(quote, calendarIntent?.getStringExtra(CalendarContract.Events.TITLE))
                assertTrue(calendarIntent?.getStringExtra(CalendarContract.Events.DESCRIPTION)?.contains("周五") == true)
            } finally {
                inst.removeMonitor(calendar)
            }
            file.appendBytes(byteArrayOf(0))
            waitUi { button(R.string.action_item_play)?.performClick() == true }
            waitUi {
                val views = tree(activity.window.decorView)
                val message = activity.getString(R.string.live_audio_missing)
                // A TextView with a TextWatcher wraps this message in an editable buffer.
                views.filterIsInstance<TextView>().any { it.text.toString() == message } &&
                    tree(views.filterIsInstance<RecordingPlayer>().single()).any {
                        it.contentDescription?.toString() == activity.getString(R.string.resume_playback)
                    }
            }
            val store = ActionItemStore(dir)
            val item = store.list(emptyList()).single()
            assertTrue(item.confirmed)
            assertEquals("Alex", item.owner)
            assertEquals(4000, item.source.offsetMs)
            assertEquals(quote, item.source.quote)
            assertEquals(1, store.list(listOf(item.copy(confirmed = false))).size)
            store.save(item.copy(dismissed = true))
            assertTrue(store.list(listOf(item.copy(confirmed = false))).isEmpty())
        } finally {
            inst.runOnMainSync { activity.finish() }
            dir.deleteRecursively()
        }
    }
}
