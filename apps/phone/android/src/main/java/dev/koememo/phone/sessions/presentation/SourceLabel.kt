package dev.koememo.phone.sessions.presentation

import android.content.Context
import dev.koememo.phone.R
import dev.koememo.phone.recording.infrastructure.inputLabel
import dev.koememo.phone.sessions.domain.isPhoneSession
import dev.koememo.phone.sessions.infrastructure.readRecordedInput
import java.io.File

internal fun Context.sourceName(dir: File): String {
    if (!dir.isPhoneSession()) return getString(R.string.watch_source)
    val input = readRecordedInput(dir) ?: return getString(R.string.phone_source)
    return when (input.type) {
        "builtin" -> inputLabel(null)
        "bluetooth" -> inputLabel(input.device)
        else -> when {
            input.legacyLabel == "手机麦克风" -> inputLabel(null)
            input.legacyLabel.startsWith("蓝牙耳机 · ") -> inputLabel(input.legacyLabel.substringAfter(" · "))
            else -> input.legacyLabel.ifBlank { getString(R.string.phone_source) }
        }
    }
}
