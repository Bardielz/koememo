package dev.koememo.phone.transcription.domain

import dev.koememo.phone.sessions.domain.SessionClip
import java.io.File

/** UTF-16 offsets in the visible body, excluding speaker names and timestamps. */
internal data class ReadingCue(val row: Int, val from: Int, val until: Int)

internal class PlaybackReading(rows: List<ManuscriptRow>) {
    private data class Interval(val start: Long, val end: Long, val cue: ReadingCue)
    private class Track(items: List<Interval>) {
        val sorted = items.sortedBy { it.start }
        val boundaries = items.flatMap { listOf(it.start, it.end) }.distinct().sorted()
        val prefixEnd = sorted.runningFold(0L) { maximum, item -> maxOf(maximum, item.end) }
    }

    private val tracks: Map<Pair<File, String>, Track>

    init {
        val groups = mutableMapOf<Pair<File, String>, MutableList<Interval>>()
        fun add(clip: SessionClip, start: Long, end: Long, cue: ReadingCue) {
            if (clip.hashMismatch || start < 0 || start >= end || cue.from >= cue.until) return
            groups.getOrPut(clip.file to clip.hash) { mutableListOf() }.add(Interval(start, end, cue))
        }
        rows.forEachIndexed { index, row ->
            when (row) {
                is ManuscriptRow.Caption -> if (row.value.line.kind == "sentence" || !row.value.repair.isNullOrBlank()) {
                    row.value.audio.forEach { slice ->
                        add(slice.clip, slice.fromUs, slice.untilUs, ReadingCue(index, 0, Int.MAX_VALUE))
                    }
                }
                is ManuscriptRow.Paragraph -> {
                    var offset = 0
                    for (part in row.parts) {
                        val line = part.line
                        val words = line.displayWords
                        if (words.isEmpty()) {
                            // An unaligned window split across paragraphs has no trustworthy subrange.
                            if (part.sourceOffset <= 0 && part.sourceOffset + part.text.length >= line.text.length) {
                                add(line.clip, (line.speechStart ?: line.start) * 1000L, (line.speechEnd ?: line.end) * 1000L,
                                    ReadingCue(index, offset - part.sourceOffset, offset + part.text.length))
                            }
                        } else for (word in words) {
                            val a = (word.from - part.sourceOffset).coerceIn(0, part.text.length)
                            val b = (word.until - part.sourceOffset).coerceIn(0, part.text.length)
                            add(line.clip, word.startMs * 1000L, word.endMs * 1000L, ReadingCue(index, offset + a, offset + b))
                        }
                        offset += part.text.length
                    }
                }
            }
        }
        tracks = groups.mapValues { Track(it.value) }
    }

    fun nextChangeMs(file: File, hash: String, positionMs: Int): Long? {
        val boundaries = tracks[file to hash]?.boundaries ?: return null
        val time = positionMs * 1000L
        val next = boundaries.binarySearch { if (it <= time) -1 else 1 }.inv()
        return boundaries.getOrNull(next)?.let { (it - time + 999) / 1000 }
    }

    fun at(file: File, hash: String, positionMs: Int): ReadingCue? {
        val track = tracks[file to hash] ?: return null
        val time = positionMs * 1000L
        val next = track.sorted.binarySearch { if (it.start <= time) -1 else 1 }.inv()
        var match: ReadingCue? = null
        var i = next - 1
        while (i >= 0 && track.prefixEnd[i + 1] > time) {
            val item = track.sorted[i--]
            if (time < item.end) {
                if (match != null && match != item.cue) return null
                match = item.cue
            }
        }
        return match
    }
}
