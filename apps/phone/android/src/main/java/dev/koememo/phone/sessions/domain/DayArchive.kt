package dev.koememo.phone.sessions.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

internal data class RecordingInterval(val startMs: Long, val endMs: Long?)

/** Archive membership changes only between complete runs, never at a segment or VAD boundary. */
internal fun archiveDays(intervals: Collection<RecordingInterval>, zone: ZoneId): Map<RecordingInterval, LocalDate> {
    fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    val byDay = intervals.sortedBy { it.startMs }.groupBy { date(it.startMs) }
    val days = intervals.associateWith { date(it.startMs) }.toMutableMap()
    for ((day, after) in byDay) {
        val previous = day.minusDays(1)
        val before = byDay[previous] ?: continue
        val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val radius = 2 * 60 * 60_000L
        if (after.first().startMs > midnight + radius ||
            (before.last().endMs ?: before.last().startMs) < midnight - radius) continue
        val nearby = before + after
        var longest = 0L
        var boundary = midnight
        var busyUntil = Long.MIN_VALUE
        for (i in 1 until nearby.size) {
            val last = nearby[i - 1]
            val end = last.endMs ?: continue
            busyUntil = maxOf(busyUntil, end)
            val start = nearby[i].startMs
            if (busyUntil !in midnight-radius..midnight+radius || start !in midnight-radius..midnight+radius) continue
            val gap = start - busyUntil
            val middle = busyUntil + gap / 2
            if (gap >= 30 * 60_000L && (gap > longest || gap == longest && abs(middle-midnight) < abs(boundary-midnight))) {
                longest = gap
                boundary = middle
            }
        }
        if (longest == 0L) continue
        for (run in nearby) {
            val end = run.endMs ?: continue
            if (run.startMs !in midnight-radius..midnight+radius || date(run.startMs) != date(end)) continue
            days[run] = if (run.startMs < boundary) previous else day
        }
    }
    return days
}
