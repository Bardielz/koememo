package dev.koememo.phone

import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.speakers.domain.SpeakerTurn
import dev.koememo.phone.transcription.domain.AlignedWord
import dev.koememo.phone.transcription.domain.wordSpeaker
import dev.koememo.phone.transcription.domain.intervalSpeaker
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.domain.paragraphSeparator
import dev.koememo.phone.transcription.domain.transcriptParagraphs
import dev.koememo.phone.transcription.infrastructure.lab.meetingNotes
import dev.koememo.phone.transcription.infrastructure.lab.meetingPrompt
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class TranscriptParagraphTest {
    private val clip = SessionClip(File("x.aac"), "hash", null, null, false)
    private fun line(t: Int, vararg ids: Int, text: String = "短句。") = TranscriptLine(clip, t, t + 15000, text,
        null, ids.toList(), ids.joinToString(), null, null, null)
    @Test fun paragraphsKeepSourceWindowsAndSplitTurnsGapsAndAmbiguity() {
        val rows = listOf(line(0, 1), line(15000, 1), line(30000, 2), line(48000, 2),
            line(63000, 1, 2), line(78000, 1, 2), line(93000, 1))
        val result = transcriptParagraphs(rows)
        assertEquals(listOf(2, 1, 1, 2, 1), result.map { it.size })
        assertEquals(rows, result.flatten().map { it.line })
        assertEquals(" ", paragraphSeparator("hello.", "Tomorrow"))
        assertEquals("", paragraphSeparator("你好。", "明天"))
        assertEquals("", paragraphSeparator("数值 3.", "14"))
    }
    @Test fun onlyExclusiveSpeechCountsTowardWordAttribution() {
        val turns = listOf(SpeakerTurn(0, 75, 1), SpeakerTurn(10, 60, 1), SpeakerTurn(65, 100, 2))
        assertEquals(1, wordSpeaker(0, 100, turns))
        assertNull(wordSpeaker(50, 100, turns))
        assertNull(intervalSpeaker(0, 100, turns))
        assertNull(wordSpeaker(101, 120, turns))
        assertNull(intervalSpeaker(0, 100, listOf(SpeakerTurn(0, 60, 1)), requireFull = true))
        assertNull(intervalSpeaker(0, 100, listOf(SpeakerTurn(30, 40, 1))))
        assertNull(wordSpeaker(0, 100, listOf(SpeakerTurn(0, 100, 0))))
    }

    @Test fun anInternalPauseSplitsASingleSourceAndKeepsTextOffsets() {
        val source = line(0, 1, text = "等一下继续").copy(alignedWords = listOf(
            AlignedWord(0, 3, 0, 600, 1), AlignedWord(3, 5, 3000, 3500, 1)))
        val groups = transcriptParagraphs(listOf(source))
        assertEquals(listOf("等一下", "继续"), groups.map { it.single().text })
        assertEquals(3, groups.last().single().sourceOffset)
        assertSame(source, groups.last().single().line)
    }

    @Test fun threeShortSentencesFormAReadingParagraph() {
        val rows = (0..3).map { line(it * 15000, 1, text = "好了。") }
        assertEquals(listOf(3, 1), transcriptParagraphs(rows).map { it.size })
    }

    @Test fun longMonologueBreaksAfterSentenceAndRetainsEdit() {
        val rows = listOf(line(0, 1).copy(edit = "文".repeat(120) + "。"), line(15000, 1))
        assertEquals(2, transcriptParagraphs(rows).size)
        assertTrue(meetingPrompt("notes", rows).contains(rows.first().edit!!))
    }
    @Test fun longSentenceCrossesWindowsAndBreaksInsideTheLastWindow() {
        val rows = listOf(line(0, 1, text = "甲".repeat(220)), line(15000, 1, text = "乙".repeat(220)),
            line(30000, 1, text = "说完了！”下一句。"))
        val groups = transcriptParagraphs(rows)
        assertEquals(2, groups.size)
        assertEquals(rows[0].text + rows[1].text + "说完了！”", groups.first().joinToString("") { it.text })
        assertEquals("下一句。", groups.last().single().text)
        assertSame(rows.last(), groups.first().last().line)
        assertSame(rows.last(), groups.last().single().line)
    }

    @Test fun noLengthOnlyBreakAndPeriodsInsideEnglishArePreserved() {
        val prefix = "continued ".repeat(45)
        val rows = listOf(line(0, 1, text = prefix + "Dr."),
            line(15000, 1, text = "May measured 3.14 volts. Next sentence."))
        val paragraphs = transcriptParagraphs(rows).map { group -> group.joinToString("") { it.text }.trim() }
        assertEquals(listOf(prefix + "Dr. May measured 3.14 volts.", "Next sentence."), paragraphs)
    }
    @Test fun notesReferenceOnlySuppliedTimes() {
        val rows = listOf(line(0, 1), line(15000, 2))
        assertEquals(15000, meetingNotes("NOTE [0:00:15] (ACTION) 交报告\nNEXT", rows).single().start)
        assertTrue(meetingNotes("NEXT", rows).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { meetingNotes("NOTE [0:00:08] (ACTION) 交报告\nNEXT",rows) }
        assertThrows(IllegalArgumentException::class.java) { meetingNotes("NOTE [0:00:15] (ACTION) 交报告", rows) }
    }
}
