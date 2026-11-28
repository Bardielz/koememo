package dev.koememo.phone.transcription.presentation

import android.content.Context
import dev.koememo.phone.R
import dev.koememo.phone.transcription.domain.*

internal fun LiveLine.label(context: Context) = when (kind) {
    "gap" -> context.getString(R.string.live_gap)
    "error" -> context.getString(R.string.live_failed)
    else -> text
}

internal fun LiveCaption.label(context: Context, expanded: Boolean = false): String = when (notice) {
    CaptionStatus.LOADING -> context.getString(R.string.live_loading)
    CaptionStatus.LISTENING -> context.getString(R.string.live_listening)
    CaptionStatus.EMPTY -> context.getString(R.string.live_empty)
    CaptionStatus.FAILED -> context.getString(R.string.live_failed)
    null -> buildList {
        if (expanded) recent.forEach { add(it.label(context)) } else last?.let { add(it.label(context)) }
        if (draft.isNotEmpty()) add(draft)
    }.joinToString("\n")
}
