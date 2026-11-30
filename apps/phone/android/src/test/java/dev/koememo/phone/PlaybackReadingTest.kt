package dev.koememo.phone

import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.transcription.domain.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PlaybackReadingTest {
    private val clip = SessionClip(File("one.aac"), "verified", null, null, false)
    private val source = TranscriptLine(clip, 100, 900, "甲乙", null, emptyList(), "", null, null, null,
        alignedWords = listOf(AlignedWord(0, 1, 130, 350, null), AlignedWord(1, 2, 480, 800, null)))
    private fun row(line: TranscriptLine) = ManuscriptRow.Paragraph(listOf(ReadingPart(line, line.text)))

    @Test fun speakerFilterUsesIdsOfTheDisplayedWordsAndKeepsMixedPassagesWhole() {
        val mixed = source.copy(speakers = listOf(4, 7), alignedWords = listOf(
            AlignedWord(0, 1, 130, 350, 4), AlignedWord(1, 2, 480, 800, 7)))
        assertEquals(listOf(4, 7), row(mixed).speakerIds())
        val second = ManuscriptRow.Paragraph(listOf(ReadingPart(mixed, "乙", 1)))
        assertEquals(listOf(7), second.speakerIds())
        assertEquals(listOf(4, 7), row(mixed.copy(edit = "校订原文")).speakerIds())
        assertTrue(row(source.copy(speakers = listOf(0))).speakerIds().isEmpty())
        val caption = SavedCaption(LiveLine("sentence", 0, 100, "甲乙"), emptyList(), null, null, "同名",
            speakerIds = listOf(4, 7, 4))
        assertEquals(listOf(4, 7), ManuscriptRow.Caption(caption).speakerIds())
    }

    @Test fun followsVerifiedIntervalsOnlyAndSchedulesTheirBoundaries() {
        val reading = PlaybackReading(listOf(row(source)))
        fun at(ms: Int) = reading.at(clip.file, clip.hash, ms)
        assertNull(at(129)); assertEquals(ReadingCue(0, 0, 1), at(130))
        assertNull(at(350)); assertEquals(130L, reading.nextChangeMs(clip.file, clip.hash, 350))
        assertEquals(ReadingCue(0, 1, 2), at(480)); assertNull(at(800))
        assertNull(reading.at(clip.file, "new version", 500))
        assertNull(reading.at(File("other.aac"), clip.hash, 500))
    }

    @Test fun editsUseTheWholeUnitAndAmbiguousWindowsDoNotInventWordTimings() {
        val edit = source.copy(edit = "修订后的句子")
        val reading = PlaybackReading(listOf(row(edit)))
        assertEquals(ReadingCue(0, 0, edit.text.length), reading.at(clip.file, clip.hash, 500))
        val split = PlaybackReading(listOf(ManuscriptRow.Paragraph(listOf(ReadingPart(edit, "句子", 4)))))
        assertNull(split.at(clip.file, clip.hash, 500))
        assertNull(PlaybackReading(listOf(row(source), row(edit))).at(clip.file, clip.hash, 500))
    }
}
