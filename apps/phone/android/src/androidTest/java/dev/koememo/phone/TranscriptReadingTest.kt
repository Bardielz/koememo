package dev.koememo.phone

import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.content.Intent
import dev.koememo.phone.transcription.presentation.CaptionRow
import dev.koememo.phone.playback.presentation.RecordingPlayer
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
import dev.koememo.phone.sessions.presentation.recordingReaderIntent
import dev.koememo.phone.speakers.domain.SpeakerProfiles
import dev.koememo.phone.speakers.domain.SpeakerTurn
import dev.koememo.phone.speakers.infrastructure.SpeakerStore
import dev.koememo.phone.transcription.domain.ManuscriptRow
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
import dev.koememo.phone.transcription.infrastructure.offline.LocalTranscription
import dev.koememo.sync.TimelineJournal
import dev.koememo.sync.sha256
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

    private fun silence(file: File, seconds: Int) {
        val rate = 16000
        val size = rate * 2 * seconds
        val wav = java.nio.ByteBuffer.allocate(44 + size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(size)
        file.writeBytes(wav.array())
    }

    @Test fun transcribeFromWatchDetailProcessesOnlyTheSelectedRun() {
        val choice = AsrChoice.legacy
        org.junit.Assume.assumeTrue(choice.family.directory(ctx).isDirectory)
        val root = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "watch-detail").toFile()
        val journal = File(dir, TimelineJournal.FILE)
        listOf("earlier", "today").forEachIndexed { index, id ->
            val file = File(dir, "$id.aac")
            silence(file, index + 2)
            journal.appendText(JSONObject().put("event", "run_started").put("run", id)
                .put("elapsed_ms", index + 1).put("wall_ms", 1795107227077L + index * 10000L)
                .put("sample_rate", 16000).toString() + "\n")
            journal.appendText(JSONObject().put("event", "segment_closed").put("run", id)
                .put("file", file.name).put("sha256", file.sha256()).put("playback_start_us", 0)
                .put("end_pts_us", (index + 2) * 1000000L).toString() + "\n")
        }
        val settings = ctx.getSharedPreferences("asr-model", 0)
        val previous = settings.getString("selected", null)
        settings.edit().putString("selected", choice.key).commit()
        val clips = loadAudioSession(dir).clips.associateBy { it.file.nameWithoutExtension }
        fun completed(id: String) = LocalTranscription(ctx, clips.getValue(id), choice).snapshot().optBoolean("complete")
        val screen = inst.startActivitySync(ctx.recordingReaderIntent(dir)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("watchRun", "today"))
        try {
            val deadline = SystemClock.uptimeMillis() + 90000
            var clicked = false
            while (!clicked && SystemClock.uptimeMillis() < deadline) {
                inst.runOnMainSync {
                    clicked = views(screen.window.decorView).filterIsInstance<android.widget.Button>().firstOrNull {
                        it.isShown && it.isEnabled && it.text == ctx.getString(R.string.transcribe_watch_run)
                    }?.performClick() == true
                }
                if (!clicked) SystemClock.sleep(100)
            }
            assertTrue("Missing transcription action", clicked)
            while (!completed("today") && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(200)
            assertTrue("Selected run was not transcribed", completed("today"))
            assertFalse("A sibling run was transcribed", completed("earlier"))
        } finally {
            inst.runOnMainSync { screen.finish() }
            settings.edit().putString("selected", previous).commit()
            File(ctx.filesDir, "transcripts/stream-v1/${dir.name}").deleteRecursively()
            dir.deleteRecursively()
        }
    }

    @Test fun mediaClockMovesUnderlineFromFirstToSecondAlignedWord() {
        val root = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "playback").toFile()
        val file = File(dir, "clock.aac")
        silence(file, 4)
        val clip = loadAudioSession(dir).clips.single()
        val settings = ctx.getSharedPreferences("asr-model", 0)
        val old = settings.getString("selected", null)
        val choice = AsrChoice.legacy
        settings.edit().putString("selected", choice.key).commit()
        val checkpoint = File(ctx.filesDir, "transcripts/${choice.key}-15s-v1-${clip.hash}.json")
        val window = JSONObject().put("start_ms", 0).put("end_ms", 4000).put("text", "甲乙")
            .put("words", JSONArray("[[\"甲\",0,1400],[\"乙\",1600,3600]]"))
        val windows = JSONArray().put(window)
        repeat(25) { index ->
            val ms = 8000 + index * 5000
            windows.put(JSONObject().put("start_ms", ms).put("end_ms", ms + 500).put("text", "Later $index"))
        }
        writeJson(AtomicFile(checkpoint), JSONObject().put("windows", windows))
        val activity = inst.startActivitySync(Intent(ctx, TranscriptionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("path", dir.path))
        try {
            val rootView = activity.window.decorView
            val observed = mutableSetOf<String>()
            var started = false
            val deadline = SystemClock.uptimeMillis() + 8000
            while (SystemClock.uptimeMillis() < deadline && observed.size < 2) {
                inst.runOnMainSync {
                    val list = views(rootView).filterIsInstance<ListView>().single()
                    val view = list.getChildAt(0) as? CaptionRow ?: return@runOnMainSync
                    if (!started) { started = true; list.performItemClick(view, 0, 0) }
                    val text = view.words.text as? android.text.Spanned ?: return@runOnMainSync
                    text.getSpans(0, text.length, android.text.style.CharacterStyle::class.java)
                        .filter { it.javaClass.simpleName == "SoundingText" }.forEach {
                            observed.add(text.subSequence(text.getSpanStart(it), text.getSpanEnd(it)).toString())
                        }
                }
                SystemClock.sleep(60)
            }
            assertEquals(listOf("甲", "乙"), observed.toList())
            inst.runOnMainSync {
                val rail = views(rootView).filterIsInstance<ParagraphRail>().single()
                val arguments = android.os.Bundle().apply {
                    putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 25f)
                }
                assertTrue(rail.performAccessibilityAction(android.R.id.accessibilityActionSetProgress, arguments))
            }
            fun awaitScroll(atFirst: Boolean) {
                val until = SystemClock.uptimeMillis() + 1500
                var first = -1
                while (SystemClock.uptimeMillis() < until) {
                    inst.runOnMainSync { first = views(rootView).filterIsInstance<ListView>().single().firstVisiblePosition }
                    if ((first == 0) == atFirst) return
                    SystemClock.sleep(20)
                }
                fail("Scroll position remained at $first")
            }
            awaitScroll(false)
            inst.runOnMainSync {
                val resume = views(rootView).filterIsInstance<android.widget.Button>().single {
                    it.text == ctx.getString(R.string.transcript_return_playback)
                }
                assertTrue(resume.isShown)
                resume.performClick()
            }
            awaitScroll(true)
        } finally {
            inst.runOnMainSync { activity.finish() }
            settings.edit().putString("selected", old).commit()
            checkpoint.delete()
            dir.deleteRecursively()
        }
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

    @Test fun aRecordingWithoutTextCanPlayFromItsDetailPage() {
        val root = File(ctx.filesDir, "audio/${dev.koememo.phone.sessions.domain.PHONE_SOURCE}").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "audio-only").toFile()
        val source = File(dir, "test.aac").canonicalFile.apply { silence(this, 3) }
        val screen = inst.startActivitySync(ctx.recordingReaderIntent(dir).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            var started = false
            var prepared = false
            val until = SystemClock.uptimeMillis() + 5000
            while (!prepared && SystemClock.uptimeMillis() < until) {
                inst.runOnMainSync {
                    val all = views(screen.window.decorView)
                    val player = all.filterIsInstance<RecordingPlayer>().single()
                    assertFalse(all.filterIsInstance<TextView>().any { it.text == ctx.getString(R.string.open_full_transcript) && it.isShown })
                    if (!started && player.isShown && player.currentFile == source) {
                        started = views(player).single { it.contentDescription == ctx.getString(R.string.play_audio) }.performClick()
                    }
                    prepared = player.preparedFile == source
                }
                if (!prepared) SystemClock.sleep(50)
            }
            assertTrue("Audio-only recording should play without opening a reader", prepared)
        } finally {
            inst.runOnMainSync { screen.finish() }
            dir.deleteRecursively()
        }
    }

    @Test fun recordingTimeCaptionsOpenInTheTranscriptReaderWithoutAnOfflineResult() {
        val audio = File(ctx.filesDir, "audio/${dev.koememo.phone.sessions.domain.PHONE_SOURCE}").apply { mkdirs() }
        val dir = Files.createTempDirectory(audio.toPath(), "captions").toFile()
        val source = File(dir, "source.aac").canonicalFile.apply { silence(this, 12) }
        val sentence = "A recorded sentence. ".repeat(20).trim()
        CaptionJournal(dir).append(LiveLine("sentence", 0, 16000, sentence))
        CaptionJournal(dir).append(LiveLine("gap", 16000, 32000, ""))
        val monitor = inst.addMonitor(TranscriptionActivity::class.java.name, null, false)
        var reader: android.app.Activity? = null
        try {
            ctx.startActivity(Intent(ctx, LibraryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("segments", dir.path))
            val activity = requireNotNull(inst.waitForMonitorWithTimeout(monitor, 5000))
            reader = activity
            val detail = activity.window.decorView
            lateinit var player: RecordingPlayer
            inst.runOnMainSync { player = views(detail).filterIsInstance<RecordingPlayer>().single() }
            var opened = false
            var previewState = ""
            for (i in 0 until 100) {
                inst.runOnMainSync {
                    val preview = views(detail).filterIsInstance<TextView>().firstOrNull { it.text.startsWith("A recorded sentence") }
                    previewState = "lines=${preview?.lineCount}, file=${player.currentFile}, expected=$source"
                    // Text can be laid out before Android draws the new player background.
                    if (preview?.lineCount == 2 && player.currentFile == source && !player.background.bounds.isEmpty) {
                        assertTrue(preview.layout.getEllipsisCount(1) > 0)
                        val band = player.background as android.graphics.drawable.LayerDrawable
                        val outer = band.getDrawable(0)
                        val inner = band.getDrawable(band.numberOfLayers - 1)
                        val outerArc = android.graphics.Outline().also(outer::getOutline).radius
                        val innerArc = android.graphics.Outline().also(inner::getOutline).radius
                        val inset = (6 * player.resources.displayMetrics.density + 0.5f).toInt()
                        assertEquals(android.graphics.Rect(outer.bounds).apply { inset(inset, inset) }, inner.bounds)
                        assertEquals(outerArc - inset, innerArc, 0.01f)
                        assertTrue(views(detail).none { it is ParagraphRail })
                        opened = (preview.parent as View).performClick()
                    }
                }
                if (opened) break
                SystemClock.sleep(50)
            }
            assertTrue(previewState, opened)
            inst.waitForIdleSync()
            inst.runOnMainSync {
                val root = player.rootView
                assertNotSame(detail, root)
                val list = views(root).filterIsInstance<ListView>().single()
                assertEquals(2, list.count - list.headerViewsCount)
                assertEquals(source.canonicalFile, player.currentFile?.canonicalFile)
                val rail = views(root).filterIsInstance<ParagraphRail>().single()
                assertTrue(rail.performAccessibilityAction(android.R.id.accessibilityActionSetProgress, Bundle().apply {
                    putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 2f)
                }))
                val resume = views(root).filterIsInstance<TextView>().single { it.text == ctx.getString(R.string.transcript_return_playback) }
                assertFalse("Browsing before playback should keep the return button hidden", resume.isShown)
                assertFalse(views(player).filterIsInstance<android.widget.SeekBar>().single().isShown)
                assertEquals("gap", (list.adapter.getItem(list.headerViewsCount + 1) as ManuscriptRow.Caption).value.line.kind)
                views(root).filterIsInstance<EditText>().single().setText("recorded")
                assertEquals(1, list.count - list.headerViewsCount)
                assertEquals(sentence, (list.adapter.getItem(list.headerViewsCount) as ManuscriptRow.Caption).value.line.text)
                assertTrue(player.playFrom(source, 1500))
            }
            for (i in 0 until 100) {
                var prepared = false
                inst.runOnMainSync { prepared = player.preparedFile == source && player.currentOffset >= 1500 }
                if (prepared) break
                SystemClock.sleep(50)
            }
            inst.runOnMainSync {
                player.pauseForNavigation()
                assertEquals(source, player.preparedFile)
            }
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            inst.waitForIdleSync()
            inst.runOnMainSync {
                assertSame(detail, player.rootView)
                assertTrue(player.isShown)
                assertEquals(source, player.preparedFile)
                assertTrue(player.currentOffset >= 1500)
            }
        } finally {
            inst.removeMonitor(monitor)
            inst.runOnMainSync { reader?.finish() }
            dir.deleteRecursively()
        }
    }

    @Test fun railNavigatesAndFiltersSpeakerParagraphs() {
        val audio = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(audio.toPath(), "rail").toFile()
        val file = File(dir, "fixture.aac").apply { writeText(dir.name) }
        val clip = loadAudioSession(dir).clips.single()
        val choice = AsrChoice.legacy
        val spanEnd = 620_000_000L
        File(dir, dev.koememo.sync.TimelineJournal.FILE).writeText(listOf(
            JSONObject().put("event","run_started").put("sample_rate",48000).put("wall_ms",0)
                .put("elapsed_ms",0).put("run","test"),
            JSONObject().put("event","segment_closed").put("run","test").put("file",file.name)
                .put("sha256",clip.hash).put("playback_start_us",0).put("end_pts_us",spanEnd)
        ).joinToString("\n"))
        CaptionJournal(dir).append(LiveLine("sentence", 0, 16000, "Earlier live words"))
        CaptionJournal(dir).append(LiveLine("sentence", 600L * 16000, 601L * 16000, "Still reading this sentence"))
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
                inst.runOnMainSync { list = views(root).filterIsInstance<ListView>().first(); ready = list.count == 41 }
                if (ready) break
                SystemClock.sleep(50)
            }
            inst.runOnMainSync {
                assertEquals(41, list.count)
                val search = views(root).filterIsInstance<EditText>().single()
                assertEquals(View.GONE, search.visibility)
                val toolbar = views(root).filterIsInstance<com.google.android.material.appbar.MaterialToolbar>().single()
                val searchAction = views(toolbar).first { it.contentDescription == ctx.getString(R.string.reader_search) }
                searchAction.performClick()
                assertTrue(search.isShown)

                search.setText("Earlier live words")
                assertEquals(0, list.count)
                search.setText("Still reading")
                assertEquals(1, list.count)
                assertEquals("Still reading this sentence", (list.adapter.getItem(0) as ManuscriptRow.Caption).value.line.text)
                searchAction.performClick()
                assertEquals(View.GONE, search.visibility)
                val legend = views(root).filterIsInstance<dev.koememo.phone.transcription.presentation.reading.SpeakerLegendView>().single()
                fun selectSpeaker() = views(legend).filterIsInstance<android.widget.RadioButton>().first { it.text.contains("乙") }.performClick()
                selectSpeaker()
                assertEquals(20, list.count)
                assertTrue((0 until list.count).all { ((list.adapter.getItem(it) as ManuscriptRow.Paragraph).parts.first().line.speakers) == listOf(2) })
                selectSpeaker()
                assertEquals(41, list.count)
            }
            inst.waitForIdleSync()
            inst.runOnMainSync {
                fun tint(i: Int): Int {
                    val text = (list.getChildAt(i) as CaptionRow).words.text as Spanned
                    val span = text.getSpans(0, text.length, BackgroundColorSpan::class.java).single()
                    assertTrue(text.getSpanStart(span) >= 0)
                    return span.backgroundColor
                }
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
                val activeRow = list.getChildAt(0) as CaptionRow
                assertEquals(View.GONE, activeRow.time.visibility)
                assertFalse(list.isVerticalScrollBarEnabled)
                assertTrue(views(root).none { it is android.widget.SeekBar && it.isShown })
                assertTrue(activeRow.contentDescription.contains("乙"))
                val manuscript = android.widget.TextView(activeRow.context).apply {
                    setTextAppearance(R.style.KoeManuscript)
                }
                assertEquals(manuscript.typeface, activeRow.words.typeface)
                assertFalse(activeRow.words.typeface.isBold)
                val expectedSize = android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_SP, 17f, activeRow.resources.displayMetrics)
                assertEquals(expectedSize, activeRow.words.textSize, 0.6f)
                assertTrue(activeRow.words.lineSpacingMultiplier > 1f)
                val toolbar = views(root).filterIsInstance<com.google.android.material.appbar.MaterialToolbar>().first()
                toolbar.showOverflowMenu()
            }
            clickAccessibleText(ctx.getString(R.string.reader_rail_side))
            clickAccessibleText(ctx.getString(R.string.reader_right))
            inst.waitForIdleSync()
            inst.runOnMainSync {
                val rail = views(root).filterIsInstance<ParagraphRail>().single()
                assertTrue(rail.left >= list.right)
                assertEquals(19, list.firstVisiblePosition)
                assertTrue(reading.getBoolean("rail_right", false))
                views(root).filterIsInstance<EditText>().first().setText("段落 19 ")
                assertEquals(1, list.count)
                val single = views(root).filterIsInstance<ParagraphRail>().single()
                assertEquals(View.VISIBLE, single.visibility)
                assertTrue(single.performClick())
                val excerpt = views(root).filterIsInstance<dev.koememo.phone.transcription.presentation.reading.ParagraphExcerptCard>().single()
                assertTrue(views(excerpt).filterIsInstance<android.widget.TextView>().any { it.isShown && it.text.contains("段落 19") })
                (activity as androidx.activity.ComponentActivity).onBackPressedDispatcher.onBackPressed()
                assertFalse(activity.isFinishing)
                assertFalse(single.dismissPreview())
            }
        } finally {
            inst.runOnMainSync { activity.finish() }
            settings.edit().putString("selected", previous).commit()
            reading.edit().putBoolean("rail_right", previousSide).commit()
            checkpoint.delete(); dir.deleteRecursively()
        }
    }

    @Test fun inlineSpeakerTintsCanChangeInsideOneSentenceWithAnUncoloredOverlap() {
        val root = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "word-tints").toFile()
        File(dir, "fixture.aac").writeText(dir.name)
        val clip = loadAudioSession(dir).clips.single()
        val choice = AsrChoice.legacy
        val text = "甲说一起乙答。"
        val words = JSONArray().put(JSONArray(listOf("甲说", 0, 450)))
            .put(JSONArray(listOf("一起", 450, 750))).put(JSONArray(listOf("乙答。", 750, 1300)))
        val window = JSONObject().put("start_ms", 0).put("end_ms", 1300).put("text", text).put("words", words)
        val checkpoint = File(ctx.filesDir, "transcripts/${choice.key}-15s-v1-${clip.hash}.json")
        writeJson(AtomicFile(checkpoint), JSONObject().put("windows", JSONArray().put(window)))
        val store = SpeakerStore(ctx, dir)
        store.save(store.analysis(), clip, listOf(SpeakerTurn(0, 750, 1), SpeakerTurn(450, 1300, 2)),
            SpeakerProfiles(mutableListOf()))
        val settings = ctx.getSharedPreferences("asr-model", 0)
        val previous = settings.getString("selected", null)
        settings.edit().putString("selected", choice.key).commit()
        val screen = inst.startActivitySync(Intent(ctx, TranscriptionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("path", dir.path))
        try {
            val deadline = SystemClock.elapsedRealtime() + 8000
            while (true) {
                var checked = false
                inst.runOnMainSync {
                    val list = views(screen.window.decorView).filterIsInstance<ListView>().single()
                    val styled = (list.getChildAt(0) as? CaptionRow)?.words?.text as? Spanned ?: return@runOnMainSync
                    assertEquals(1, list.count)
                    assertFalse(list.isVerticalScrollBarEnabled)
                    assertEquals(text, styled.toString())
                    val colors = styled.getSpans(0, styled.length, BackgroundColorSpan::class.java)
                        .associate { styled.subSequence(styled.getSpanStart(it), styled.getSpanEnd(it)).toString() to it.backgroundColor }
                    assertEquals(setOf("甲说", "乙答。"), colors.keys)
                    assertNotEquals(colors["甲说"], colors["乙答。"])
                    checked = true
                }
                if (checked) break
                assertTrue("Reader did not display the fixture", SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(50)
            }
        } finally {
            inst.runOnMainSync { screen.finish() }
            settings.edit().putString("selected", previous).commit()
            checkpoint.delete(); dir.deleteRecursively()
        }
    }

    @Test fun fillOneGapFromAudioAndKeepTheFollowingCaption() {
        val fixture = File(ctx.cacheDir, "stream-validation.aac")
        org.junit.Assume.assumeTrue(fixture.isFile && AsrChoice.legacy.family.directory(ctx).isDirectory)
        val root = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "single-gap").toFile()
        val file = fixture.copyTo(File(dir, "part.aac"))
        val hash = loadAudioSession(dir).clips.single().hash
        File(dir, dev.koememo.sync.TimelineJournal.FILE).writeText(listOf(
            JSONObject().put("event", "run_started").put("sample_rate", 16000)
                .put("wall_ms", 0).put("elapsed_ms", 0).put("run", "gap"),
            JSONObject().put("event", "segment_closed").put("run", "gap").put("file", file.name)
                .put("sha256", hash).put("playback_start_us", 0).put("end_pts_us", 30_000_000)
        ).joinToString("\n"))
        val journal = CaptionJournal(dir)
        val gap = LiveLine("gap", 0, 16000 * 11L, "")
        val tail = LiveLine("sentence", 16000 * 12L, 16000 * 14L, "Untouched live text")
        journal.append(gap)
        journal.append(tail)
        val settings = ctx.getSharedPreferences("asr-model", 0)
        val previous = settings.getString("selected", null)
        settings.edit().putString("selected", AsrChoice.legacy.key).commit()
        val screen = inst.startActivitySync(Intent(ctx, TranscriptionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("path", dir.path))
        try {
            fun await(check: () -> Boolean) {
                val deadline = SystemClock.elapsedRealtime() + 30000
                while (SystemClock.elapsedRealtime() < deadline) {
                    var ok = false
                    inst.runOnMainSync { ok = check() }
                    if (ok) return
                    SystemClock.sleep(50)
                }
                fail("Timed out waiting for the gap to update")
            }
            lateinit var list: ListView
            await {
                list = views(screen.window.decorView).filterIsInstance<ListView>().single()
                list.count == 2 && (list.adapter.getItem(0) as ManuscriptRow.Caption).value.audio.isNotEmpty()
            }
            inst.runOnMainSync { list.performItemClick(list.getChildAt(0), 0, list.adapter.getItemId(0)) }
            clickAccessibleText(ctx.getString(R.string.fill_gap))
            await { (list.adapter.getItem(0) as ManuscriptRow.Caption).value.repair != null }
            inst.runOnMainSync {
                val repaired = (list.adapter.getItem(0) as ManuscriptRow.Caption).value
                assertEquals(1, Regex("communication channels", RegexOption.IGNORE_CASE).findAll(repaired.repair!!).count())
                assertEquals(tail, (list.adapter.getItem(1) as ManuscriptRow.Caption).value.line)
                list.performItemClick(list.getChildAt(0), 0, list.adapter.getItemId(0))
            }
            await {
                views(screen.window.decorView)
                    .any { it.isShown && it.contentDescription == screen.getString(R.string.pause_playback) }
            }
            assertEquals(listOf(gap, tail), journal.read())
        } finally {
            inst.runOnMainSync { screen.finish() }
            settings.edit().putString("selected", previous).commit()
            dir.deleteRecursively()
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
