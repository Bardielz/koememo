package dev.koememo.phone

import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.speakers.domain.SpeakerProfiles
import dev.koememo.phone.speakers.domain.SpeakerTurn
import dev.koememo.phone.speakers.infrastructure.*
import dev.koememo.phone.transcription.domain.SessionTermMatcher
import dev.koememo.phone.transcription.domain.TranscriptReview
import dev.koememo.phone.transcription.infrastructure.offline.*
import dev.koememo.phone.transcription.infrastructure.transcriptLines
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SessionReviewTest {
    @Test fun confirmedTermsMatchAnchoredSpeechAndLeaveAmbiguityAlone() {
        val reading = android.icu.text.Transliterator.getInstance("Han-Latin")
        fun match(text: String, vararg terms: String) =
            SessionTermMatcher(terms.toList(), reading::transliterate).changes(text)
        val original = "去北鹤村，再去北鹤村。"
        val edits = match(original, "北壳村")
        assertEquals("去北壳村，再去北壳村。", TranscriptReview.render(original, edits))
        assertTrue(edits.all { it.automatic && it.accepted })
        assertTrue(match(original, "北壳村", "北河村").isEmpty())
        assertTrue(match(original, "北壳村", "北鹤村").isEmpty())
        assertTrue(match("去北皮村", "北壳村").isEmpty())
        assertTrue(match("去北五村", "北武村").isEmpty())
        assertTrue(match("去北鹤村", "壳村").isEmpty())
    }

    @Test fun legacyNamesSurviveAsrSwitchAndEditsKeepSourceAudio() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "review").toFile()
        val file = File(dir, "1.aac").apply { writeText(dir.name) }
        val clip = loadAudioSession(dir).clips.single()
        val original = "给货架贴上三色假签"
        val change = TranscriptReview.parse(original, """[["三色假签","三色价签"]]""").single()
        val data = JSONObject().put("windows", JSONArray().put(JSONObject().put("text", original).put("start_ms", 0).put("end_ms", 2000)))
        val funChoice = AsrChoice(AsrFamily.FUN, AsrProcessor.CPU)
        val qwen = AsrChoice(AsrFamily.QWEN_SMALL, AsrProcessor.CPU)
        val legacy = SpeakerStore(ctx, dir, SpeakerMethod.FUN)
        legacy.save(legacy.analysis(), clip, listOf(SpeakerTurn(0, 2000, 1)), SpeakerProfiles(mutableListOf()))
        legacy.rename(1, "小林")
        val session = SessionSpeakers(ctx, dir)
        fun line(choice: AsrChoice) = SpeakerStore(ctx, dir, session.method()).let {
            transcriptLines(ctx, clip, choice, it.analysis(), it.names(), data).single()
        }
        try {
            assertEquals(SpeakerMethod.FUN, session.method())
            assertEquals("小林", line(funChoice).speaker)
            assertEquals("小林", line(qwen).speaker)
            val local = LocalTranscription(ctx, clip, qwen)
            local.propose(0, 2000, original, "draft", listOf(change))
            assertEquals(original, line(qwen).text)
            local.decide(0, original, change, true)
            val accepted = line(qwen)
            assertEquals("给货架贴上三色价签", accepted.text)
            assertEquals(original, accepted.original)
            assertEquals(file, accepted.clip.file)
            assertEquals(0, accepted.start)
            assertEquals(original, line(funChoice).text)
            local.correct(0, "人工确认", original, 2000)
            assertEquals("人工确认", line(qwen).text)
            local.correct(0, null)
            assertEquals(original, line(qwen).text)
            val auto = change.copy(automatic = true, accepted = true)
            val fresh = LocalTranscription(ctx, clip, funChoice)
            fresh.propose(0, 2000, original, "first-pass", listOf(auto))
            assertEquals("给货架贴上三色价签", line(funChoice).text)
            assertEquals(original, line(funChoice).confirmedText)
            fresh.decide(0, original, auto, false)
            fresh.propose(0, 2000, original, "new-context", listOf(auto))
            assertEquals(original, line(funChoice).text)
            assertTrue(line(funChoice).changes.single().dismissed)
            session.select(SpeakerMethod.DEFAULT)
            assertTrue(line(qwen).speakers.isEmpty())
            session.select(SpeakerMethod.FUN)
            assertEquals("小林", line(qwen).speaker)
        } finally {
            file.delete()
            dir.delete()
        }
    }
}
