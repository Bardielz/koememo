package dev.koememo.phone

import android.content.Context
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptModel
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptReviewWorker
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

    @Test fun sessionAliasesSupportMixedLanguageLengthsBoundariesAndUndo() {
        val from = "用kowe 和北河叔。kower 未更改。"
        val terms = listOf("KoeMemo=kowe,扣米", "北河书=北河叔，贝河叔", "KoeMemo=kowe")
        fun match(source: String, entries: List<String>) =
            SessionTermMatcher(entries) { it }.changes(source)
        val result = match(from, terms)
        assertEquals("用KoeMemo 和北河书。kower 未更改。", TranscriptReview.render(from, result))
        assertEquals(from, TranscriptReview.render(from, result.map { it.copy(accepted = false) }))
        assertTrue(match("kowe", terms + "另一名称=kowe").isEmpty())
        assertTrue(match("正确名字", listOf("正确名字", "别名=正确名字")).isEmpty())
        assertFalse(match("不支持", listOf("支持过=不支持")).single().accepted)
        assertFalse(match("用云", listOf("Cloud=云")).single().accepted)
    }

    @Test fun offlineWorkerAppliesSessionAliasesWithoutGemmaAndPreservesOriginal() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeFalse(TranscriptModel.BASE.file(ctx).isFile)
        val root = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "alias-review").toFile().canonicalFile
        val clip = File(dir, "1.aac").run { writeText(dir.name); loadAudioSession(dir).clips.single() }
        val choice = AsrChoice(AsrFamily.FUN, AsrProcessor.CPU)
        val source = "本次演示使用 kowe。"
        val windows = JSONArray().put(JSONObject().put("text", source).put("start_ms", 120).put("end_ms", 1900))
        val snapshot = File(ctx.filesDir, "transcripts/${choice.key}-15s-v1-${clip.hash}.json")
        val glossary = ctx.getSharedPreferences("confirmed-transcript-terms", Context.MODE_PRIVATE)
        val store = LocalTranscription(ctx, clip, choice)
        try {
            snapshot.parentFile!!.mkdirs()
            snapshot.writeText(JSONObject().put("windows", windows).toString())
            glossary.edit().putStringSet(dir.path, setOf("KoeMemo=kowe")).apply()
            TranscriptReviewWorker.start(ctx, dir, choice, contextual = true, automatic = true)
            val manager = WorkManager.getInstance(ctx)
            val until = SystemClock.elapsedRealtime() + 20000
            var job: WorkInfo?
            do {
                job = manager.getWorkInfosForUniqueWork(TranscriptReviewWorker.name(dir, choice)).get().firstOrNull()
                if (job?.state?.isFinished == true) break
                SystemClock.sleep(80)
            } while (SystemClock.elapsedRealtime() < until)
            assertEquals(WorkInfo.State.SUCCEEDED, job?.state)
            assertTrue(job!!.outputData.getBoolean("termsOnly", false))
            val row = store.reviews().getJSONObject("120")
            assertEquals(1900, row.getInt("end"))
            assertEquals(source, row.getString("source"))
            assertEquals("本次演示使用 KoeMemo。", TranscriptReview.render(source, TranscriptReview.changes(row, source)))
        } finally {
            glossary.edit().remove(dir.path).apply()
            snapshot.delete()
            File(ctx.filesDir, "transcript-review/${dir.name}").deleteRecursively()
            dir.deleteRecursively()
        }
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
