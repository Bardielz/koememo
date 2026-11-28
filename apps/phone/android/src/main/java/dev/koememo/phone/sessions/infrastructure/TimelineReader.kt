package dev.koememo.phone.sessions.infrastructure

import dev.koememo.sync.TimelineJournal
import dev.koememo.sync.readTimeline
import org.json.JSONObject
import java.io.File

internal fun directoryTimeline(dir: File) = File(dir, TimelineJournal.FILE).let { file ->
    if (file.isFile) file.useLines { readTimeline(it) } else emptyList()
}

internal data class RecordedInput(val type: String, val device: String, val legacyLabel: String)

internal fun readRecordedInput(directory: File): RecordedInput? = runCatching {
    File(directory, TimelineJournal.FILE).bufferedReader().use { reader ->
        val event = JSONObject(reader.readLine())
        RecordedInput(event.optString("input_type"), event.optString("input_device"), event.optString("input_label"))
    }
}.getOrNull()
