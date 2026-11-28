package dev.koememo.phone.playback.domain

import dev.koememo.sync.PlaybackSpan
import java.io.File

internal data class AudioTrack(val file: File, val durationMs: Long?, val span: PlaybackSpan?)
internal data class AudioPosition(val index: Int, val offsetMs: Int)

internal class SessionPlayback(val tracks: List<AudioTrack>, val note: String = "") {
    private val starts = tracks.runningFold(0L) { total, track -> total + (track.durationMs ?: 0) }
    val totalMs = starts.last().takeIf { it > 0 && tracks.all { track -> (track.durationMs ?: 0) > 0 } }

    fun elapsed(index: Int, offset: Int) = starts[index] + offset

    fun locate(elapsed: Long): AudioPosition? {
        val total = totalMs ?: return null
        val ms = elapsed.coerceIn(0, total)
        val match = starts.binarySearch(ms)
        val index = (if (match < 0) -match - 2 else match).coerceAtMost(tracks.lastIndex)
        return AudioPosition(index, (ms - starts[index]).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }
}
