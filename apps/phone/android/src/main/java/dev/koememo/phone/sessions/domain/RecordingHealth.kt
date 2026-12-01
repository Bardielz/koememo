package dev.koememo.phone.sessions.domain

import dev.koememo.sync.MarkPosition

/** Epoch milliseconds, with an exclusive end. Health Connect and the audio clock meet here. */
internal data class HealthInterval(val start: Long, val end: Long) {
    init { require(start < end) }
    fun overlap(other: HealthInterval): HealthInterval? {
        val from = maxOf(start, other.start)
        val until = minOf(end, other.end)
        return if (from < until) HealthInterval(from, until) else null
    }
}

internal enum class HealthMetric { WORKOUTS, STEPS, PULSE }

internal fun interface RecordingHealthSource {
    suspend fun read(period: HealthInterval, allowed: Set<HealthMetric>): RecordingHealth
}

internal enum class WorkoutKind { WALK, RUN, CYCLE, SWIM, OTHER }
internal data class Workout(val kind: WorkoutKind, val time: HealthInterval)
internal data class Pulse(val time: Long, val bpm: Long)

internal fun workoutDurations(period: HealthInterval, workouts: List<Workout>): Map<WorkoutKind, Long> =
    workouts.groupBy { it.kind }.mapValues { (_, sessions) ->
        var lastEnd = period.start
        sessions.mapNotNull { period.overlap(it.time) }.sortedBy { it.start }.sumOf {
            val duration = (it.end - maxOf(it.start, lastEnd)).coerceAtLeast(0)
            lastEnd = maxOf(lastEnd, it.end)
            duration
        }
    }.filterValues { it > 0 }

internal data class RecordingHealth(val workouts: Map<WorkoutKind, Long>, val steps: Long?, val pulse: List<Pulse>) {
    /** Observed samples only. The caller supplies the sentence or sensor window's actual clock range. */
    fun pulseDuring(from: Long, until: Long): List<Pulse> {
        if (until <= from) return emptyList()
        var i = pulse.binarySearchBy(from) { it.time }
        if (i < 0) i = -i - 1 else while (i > 0 && pulse[i - 1].time == from) i--
        val start = i
        while (i < pulse.size && pulse[i].time < until) i++
        return pulse.subList(start, i)
    }
}

/** Resolve both directions so a pause omitted from audio cannot contribute a pulse to a sentence. */
internal fun RecordingHealth.samplesForAudio(clip: SessionClip, startMs: Long, endMs: Long): List<Pulse> {
    if (clip.hashMismatch || endMs <= startMs) return emptyList()
    val run = clip.run ?: return emptyList()
    val span = clip.span ?: return emptyList()
    val end = minOf(endMs, (span.endUs - span.startUs + 999) / 1000)
    if (end <= startMs) return emptyList()
    val first = run.timeAt(span.file, startMs) ?: return emptyList()
    val last = run.timeAt(span.file, end - 1) ?: return emptyList()
    return pulseDuring(first, last + 1).filter {
        val location = run.locateWall(it.time) as? MarkPosition.Audio
        location?.file == span.file && location.hash == clip.hash && location.offsetMs.toLong() in startMs until end
    }
}

internal data class StepInterval(val time: HealthInterval, val count: Long, val source: String)

/** If the system supplies no aggregate, only disjoint, fully contained records from one source can be summed. */
internal fun unambiguousSteps(period: HealthInterval, intervals: List<StepInterval>): Long? {
    if (intervals.isEmpty() || intervals.any { it.source != intervals.first().source }) return null
    var previous = period.start
    var total = 0L
    for (item in intervals.sortedBy { it.time.start }) {
        if (item.time.start < previous || item.time.end > period.end) return null
        total += item.count
        previous = item.time.end
    }
    return total
}
