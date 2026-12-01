package dev.koememo.phone

import dev.koememo.phone.sessions.domain.RecordingInterval
import dev.koememo.phone.sessions.domain.archiveDays
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class DayArchiveTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun ms(value: String) = LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli()
    private fun run(start: String, end: String?) = RecordingInterval(ms(start), end?.let(::ms))

    @Test fun largestRealPauseSeparatesEveningFromTheFollowingDay() {
        val evening = run("2026-12-01T23:30", "2026-12-01T23:55")
        val continuation = run("2026-12-02T00:03", "2026-12-02T00:18")
        val nextDay = run("2026-12-02T01:10", "2026-12-02T01:35")
        val days = archiveDays(listOf(nextDay, continuation, evening), zone)
        assertEquals("2026-12-01", days[continuation].toString())
        assertEquals("2026-12-02", days[nextDay].toString())
    }

    @Test fun continuousAcrossMidnightAlwaysBelongsToStartDay() {
        val evening = run("2026-12-01T22:10", "2026-12-01T22:15")
        val overnight = run("2026-12-01T23:20", "2026-12-02T00:40")
        val morning = run("2026-12-02T00:45", "2026-12-02T01:15")
        val days = archiveDays(listOf(evening, overnight, morning), zone)
        assertEquals("2026-12-01", days[overnight].toString())
        assertEquals("2026-12-02", days[morning].toString())
    }

    @Test fun missingStopOrShortGapsKeepCalendarDates() {
        val evening = run("2026-12-01T23:40", "2026-12-01T23:57")
        val next = run("2026-12-02T00:09", null)
        val late = run("2026-12-02T01:00", "2026-12-02T01:15")
        val days = archiveDays(listOf(evening, next, late), zone)
        assertEquals("2026-12-02", days[next].toString())
        assertEquals("2026-12-01", days[evening].toString())
        assertEquals("2026-12-02", days[late].toString())
    }

    @Test fun remoteDatesInOnePhysicalArchiveKeepIndependentDays() {
        val old = run("2026-11-20T00:53", "2026-11-20T01:30")
        val new = run("2026-12-01T16:42", "2026-12-01T21:42")
        val days = archiveDays(listOf(old, new), zone)
        assertEquals("2026-11-20", days[old].toString())
        assertEquals("2026-12-01", days[new].toString())
    }
}
