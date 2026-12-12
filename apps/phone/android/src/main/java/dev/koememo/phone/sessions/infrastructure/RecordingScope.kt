package dev.koememo.phone.sessions.infrastructure

import java.io.File

/** A missing requested run must never widen to the entire archive. */
internal fun File.requireRun(id: String?): WatchRecordingRun? = id?.let { run ->
    requireNotNull(WatchRecordingIndex().runs(this).singleOrNull { it.id == run }) { "录音时间线尚未同步完成" }
}

internal fun scopedKey(base: String, run: String?): String {
    if (run == null) return base
    require(run.matches(Regex("[a-zA-Z0-9_-]{1,120}")))
    return "$base#$run"
}
