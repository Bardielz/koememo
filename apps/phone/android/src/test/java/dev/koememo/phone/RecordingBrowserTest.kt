package dev.koememo.phone

import dev.koememo.phone.sessions.presentation.SessionSource
import dev.koememo.phone.sessions.presentation.segmentRow
import dev.koememo.phone.sessions.presentation.sessionRow
import dev.koememo.phone.sessions.presentation.sessionTitle
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class RecordingBrowserTest {
    @Test fun aRecordingCanBeFoundByItsSavedSummary() {
        val dir = File("phone-local/20261120-005346-49f298d3")
        val row = sessionRow(dir, "Phone", java.util.Locale.US, "Weekly review", summary = "First prototype is ready")
        assertTrue(row.matches("prototype"))
        assertNull(sessionRow(dir, "Phone", java.util.Locale.US, summary = " ").summary)
    }

    @Test fun customNameKeepsTheOriginalDateAndSourceSearchable() {
        val folder = File("phone-local/20261120-005346-49f298d3")
        val row = sessionRow(folder, "手机麦克风", java.util.Locale.CHINA, "周一项目讨论")
        for (query in listOf("项目", "11/20", "00:53 手机", "49f298d3")) assertTrue(query, row.matches(query))
        assertFalse(row.matches("周二"))
    }

    @Test fun sourceFilteringUsesTheRecordingOriginAndKeepsLegacySessions() {
        val phone = sessionRow(File("phone-local/20261120-005346-49f298d3"), "Headset", java.util.Locale.US)
        val watch = sessionRow(File("watch-id/old-session"), "Watch", java.util.Locale.US)
        assertTrue(SessionSource.PHONE.includes(phone))
        assertFalse(SessionSource.PHONE.includes(watch))
        assertTrue(SessionSource.WATCH.includes(watch))
        assertFalse(SessionSource.WATCH.includes(phone))
        assertTrue(listOf(phone, watch).all(SessionSource.ALL::includes))
        assertEquals("2026-11-20", phone.recordedAt?.toLocalDate().toString())
        assertNull(watch.recordedAt)
    }

    @Test fun sessionDateIsTakenFromWatchAndSearchableInCommonFormats() {
        val folder = File("20261120-005346-49f298d3")
        val row = sessionRow(folder, "可回听", java.util.Locale.CHINA)
        assertTrue(row.title.contains("11月20日"))
        assertTrue(sessionTitle(folder, java.util.Locale.US).contains("November"))
        for (query in listOf("11/20", "11月20日", "20261120", "00:53", "49F298D3")) assertTrue(query, row.matches(query))
        assertFalse(row.matches("11-21"))
        assertEquals("old-session", sessionTitle(File("old-session")))
        assertEquals("20260230-005346-49f298d3", sessionTitle(File("20260230-005346-49f298d3")))
    }

    @Test fun legacyTimeIsLabelledAndNumericQueriesMatchTheActualSegment() {
        val file = File("run-9e8cd632-0042.aac")
        val row = segmentRow(file, 0L, "2026-11-20 10:21:07", null, "1.5 MB")
        assertTrue(row.subtitle.endsWith("1.5 MB"))
        assertEquals("片段 42", row.title)
        assertTrue(row.subtitle.startsWith("存入 "))
        assertTrue(row.matches("42"))
        assertTrue(row.matches("0042"))
        assertFalse(row.matches("7"))
        assertTrue(row.matches("AAC 9e8c"))
        assertTrue(row.matches("11/20"))
        val verified = segmentRow(file, 0L, "2026-11-20 10:21:07", "2026-11-19 08:00:00")
        assertTrue(verified.subtitle.startsWith("录于 2026-11-19"))
        assertTrue(verified.matches("11-19"))
    }
}
