package dev.koememo.phone.transcription.domain

/** Absolute 16 kHz sample offsets include muted and unrecognized intervals. */
internal data class LiveLine(val kind: String, val start: Long, val end: Long, val text: String)
internal enum class CaptionStatus { LOADING, LISTENING, EMPTY, FAILED }
internal data class LiveCaption(val last: LiveLine? = null, val draft: String = "", val notice: CaptionStatus? = null)
