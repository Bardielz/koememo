package dev.koememo.phone.transcription.infrastructure

import dev.koememo.phone.transcription.domain.LiveLine
import java.io.File
import org.json.JSONObject

internal class CaptionJournal(directory: File) {
    private val file = File(directory, FILE)
    fun append(line: LiveLine) {
        val row = JSONObject().put("kind", line.kind).put("start_frame", line.start)
            .put("end_frame", line.end).put("text", line.text)
        file.appendText("$row\n")
    }
    fun read(): List<LiveLine> = file.useLines { lines ->
        lines.mapNotNull { row ->
            // A process exit may truncate a final row. Earlier sentences remain readable.
            runCatching {
                val entry = JSONObject(row)
                LiveLine(entry.getString("kind"), entry.getLong("start_frame"), entry.getLong("end_frame"), entry.getString("text"))
            }.getOrNull()
        }.toList()
    }
    companion object { const val FILE = "live-transcript-v1.jsonl" }
}
