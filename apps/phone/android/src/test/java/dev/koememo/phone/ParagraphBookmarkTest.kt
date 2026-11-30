package dev.koememo.phone

import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.transcription.domain.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ParagraphBookmarkTest {
    private val clip = SessionClip(File("one.aac"), "verified", null, null, false)
    private val live = SavedCaption(LiveLine("sentence", 18000, 32000, "原话"),
        listOf(CaptionAudio(clip, 1_125_000, 2_000_000)), null, null, "")
    private fun row(clip: SessionClip, start: Int, end: Int): ManuscriptRow.Paragraph {
        val line = TranscriptLine(clip, start, end, "离线措辞", null, emptyList(), "", null, null, null)
        return ManuscriptRow.Paragraph(listOf(ReadingPart(line, line.text)))
    }

    @Test fun manualEditsAndNewOrderingPreserveIdentityEvenWithoutAudio() {
        val unlocated = live.copy(audio = emptyList())
        val mark = ManuscriptRow.Caption(unlocated).bookmark("原话")
        assertNull(mark.mediaMs)
        val current = ManuscriptRow.Caption(unlocated.copy(edited = "校订后的原话"))
        assertEquals(1, locateBookmarks(listOf(row(clip, 0, 1000), current), listOf(mark))[mark.key])
        assertTrue(locateBookmarks(listOf(row(clip, 0, 2000)), listOf(mark)).isEmpty())
    }

    @Test fun afterOfflineReplacementOnlyOneVerifiedSourceCanRecoverTheBookmark() {
        val mark = ManuscriptRow.Caption(live).bookmark("原话")
        val matching = row(clip, 1000, 2000)
        val other = row(clip.copy(file = File("two.aac")), 1000, 2000)
        val invalid = row(clip.copy(hashMismatch = true), 1000, 2000)
        val replaced = row(clip.copy(hash = "different"), 1000, 2000)
        assertEquals(mapOf(mark.key to 3), locateBookmarks(listOf(invalid, other, replaced, matching), listOf(mark)))
        assertTrue(locateBookmarks(listOf(matching, row(clip, 1050, 2000)), listOf(mark)).isEmpty())
    }
}
