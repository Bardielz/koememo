package dev.koememo.phone

import dev.koememo.phone.sessions.domain.AudioSession
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.transcription.domain.*
import dev.koememo.sync.PlaybackSpan
import dev.koememo.sync.RunTimeline
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SessionTranscriptTest {
    private val run = RunTimeline(48000, 0, 0)
    private val clips = listOf("a", "b").mapIndexed { i, name ->
        val span = PlaybackSpan("$name.aac", i * 2_000_000L, (i + 1) * 2_000_000L, name)
        run.spans.add(span)
        SessionClip(File(span.file), span.hash, run, span, false)
    }
    private fun clock(available: List<SessionClip> = clips) =
        CaptionClock(AudioSession(listOf(run), available, false, null))
    private val live = LiveLine("sentence", 16000, 48000, "caption across files")
    private fun transcript(clip: Int, start: Int, end: Int, edit: String? = null) =
        TranscriptLine(clips[clip], start, end, "offline", edit, emptyList(), "", null, null, null)

    @Test fun crossFileSentenceSurvivesPartialCoverageAndManualWordingStaysAuthoritative() {
        val caption = SavedCaption(live, clock().audio(live), null, null, "")
        assertEquals(MediaRange(1_000_000, 3_000_000), caption.range)
        val first = transcript(0, 1000, 2000)
        val second = transcript(1, 0, 1000)
        fun rows(lines: List<TranscriptLine>, note: SavedCaption = caption) =
            manuscriptRows(run, lines, listOf(note), emptyList(), emptyList())
        assertEquals(listOf(ManuscriptRow.Caption(caption)), rows(listOf(first)))
        assertTrue(rows(listOf(first, second)).all { it is ManuscriptRow.Paragraph })
        val corrected = caption.copy(edited = "manual wording")
        assertEquals(listOf(ManuscriptRow.Caption(corrected)), rows(listOf(first, second), corrected))
        assertTrue(rows(listOf(first.copy(edit = "offline edit")), corrected)
            .filterIsInstance<ManuscriptRow.Paragraph>().any { it.parts.first().text == "offline edit" })
    }

    @Test fun verifiedLiveEditReplacesOnlyTheUniqueAlignedWordingInALongerWindow() {
        val line = LiveLine("sentence", 0, 16000, "三色假签")
        val fixed = SavedCaption(line, clock().audio(line), "三色价签", null, "")
        val offline = transcript(0, 0, 2000).copy(original = "三色假签还有库存。")
        fun rows(source: TranscriptLine) = manuscriptRows(run, listOf(source), listOf(fixed), emptyList(), emptyList())
        val part = (rows(offline).single() as ManuscriptRow.Paragraph).parts.single()
        assertEquals("三色价签还有库存。", part.text)
        assertEquals(offline.original, part.line.original)
        assertEquals(part.text, part.line.confirmedText)
        assertEquals(2, rows(offline.copy(original = "三色假签、三色假签")).size)
        assertEquals(2, rows(offline.copy(start = 200)).size)
        assertEquals(2, rows(offline.copy(edit = "手工改写离线稿")).size)
        assertEquals(1, rows(offline.copy(original = "三色价签还有库存。")).size)
    }

    @Test fun blankRecognitionClosesAGapButCannotEraseSpokenTextOrUseUnverifiedAudio() {
        val gap = live.copy(kind = "gap", text = "")
        val extent = listOf(MediaRange(1_000_000, 3_000_000))
        fun rows(line: LiveLine) = manuscriptRows(run, emptyList(),
            listOf(SavedCaption(line, clock().audio(line), null, null, "")), extent, emptyList())
        assertTrue(rows(gap).isEmpty())
        assertEquals(1, rows(live).size)
        assertTrue(clock(clips.take(1)).audio(live).isEmpty())
        assertTrue(clock(listOf(clips[0], clips[1].copy(hashMismatch = true))).audio(live).isEmpty())
    }
}
