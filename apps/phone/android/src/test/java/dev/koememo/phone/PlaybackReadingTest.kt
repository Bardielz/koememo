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
