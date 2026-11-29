package dev.koememo.phone.transcription.domain

import dev.koememo.phone.speakers.domain.SpeakerTurn

/** Offsets address the original string in UTF-16, the same units used by Android text spans. */
internal data class AlignedWord(val from: Int, val until: Int, val startMs: Int, val endMs: Int, val speaker: Int?)

/** Require a strict majority of unambiguous audio. Repeated intervals for one voice count once. */
internal fun wordSpeaker(start: Int, end: Int, turns: List<SpeakerTurn>): Int? {
    if (end <= start) return null
    val overlaps = turns.filter { it.start < end && it.end > start && it.start < it.end }
    if (overlaps.isEmpty()) return null
    if (overlaps.size == 1) {
        val t = overlaps.single()
        return t.id.takeIf { it > 0 && 2L * (minOf(end, t.end) - maxOf(start, t.start)) > end.toLong() - start }
    }
    val edges = overlaps.flatMap { listOf(maxOf(start, it.start), minOf(end, it.end)) }.distinct().sorted()
    val durations = mutableMapOf<Int, Long>()
    for (i in 1 until edges.size) {
        val left = edges[i - 1]
        val voices = overlaps.filter { it.start <= left && it.end > left }.map { it.id }.distinct()
        val id = voices.singleOrNull() ?: continue
        if (id > 0) durations[id] = durations.getOrDefault(id, 0L) + edges[i] - left
    }
    return durations.entries.firstOrNull { it.value * 2 > end.toLong() - start }?.key
}

/** A line without aligned words may only inherit an unambiguous speaker, never a majority vote among voices. */
internal fun intervalSpeaker(start: Int, end: Int, turns: List<SpeakerTurn>, requireFull: Boolean = false): Int? {
    val overlaps = turns.filter { it.start < end && it.end > start }
    val id = overlaps.firstOrNull()?.id ?: return null
    if (id <= 0 || overlaps.any { it.id != id }) return null
    if (!requireFull) return wordSpeaker(start, end, overlaps)
    var covered = start
    for (t in overlaps.sortedBy { it.start }) {
        if (t.start > covered) return null
        covered = maxOf(covered, t.end)
    }
    return id.takeIf { covered >= end && end > start }
}
