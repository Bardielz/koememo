package dev.koememo.phone

import dev.koememo.phone.sessions.domain.SessionClip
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
        assertEquals(listOf(2, 1, 1, 1, 1, 1), result.map { it.size })
        assertEquals(rows, result.flatten().map { it.line })
        assertEquals(" ", paragraphSeparator("hello.", "Tomorrow"))
        assertEquals("", paragraphSeparator("你好。", "明天"))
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
