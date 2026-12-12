package dev.watchmemory.recording.presentation.recording

import java.util.Locale

object UiText {
    // The marker clock includes omitted silence. Wait for capture, independent of phone streaming.
    fun recordingSeconds(recording: Boolean, frames: Long, startedAt: Long, now: Long): Long? =
        if (recording && frames > 0 && startedAt > 0) (now - startedAt).coerceAtLeast(0) / 1000 else null

    fun deviceStats(battery: Int, freeBytes: Long): String =
        String.format(Locale.getDefault(), "电量 %d%% · 剩余 %.0f MB\n", battery, freeBytes / 1_000_000.0)
}
