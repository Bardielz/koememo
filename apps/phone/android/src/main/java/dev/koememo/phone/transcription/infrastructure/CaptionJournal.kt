package dev.koememo.phone.transcription.infrastructure

import dev.koememo.phone.transcription.domain.LiveLine
import java.io.File
import org.json.JSONObject

internal class CaptionJournal(directory: File, private val model: String? = null) {
    private val file = File(directory, FILE)
    fun append(line: LiveLine) {
        val row = JSONObject().put("kind", line.kind).put("start_frame", line.start)
            .put("end_frame", line.end).put("text", line.text)
        if (model != null) row.put("model", model).put("sample_rate", 16000)
        file.appendText("$row\n")
    }
    fun read(): List<LiveLine> = readLines { it.toList() }
    fun preview(): List<LiveLine> = readLines { lines ->
        lines.filter { it.kind == "sentence" && it.text.isNotBlank() }.take(2).toList()
    }
    private fun readLines(select: (Sequence<LiveLine>) -> List<LiveLine>): List<LiveLine> = file.useLines { lines ->
        select(lines.mapNotNull { row ->
            // A process exit may truncate a final row. Earlier sentences remain readable.
            runCatching {
                val entry = JSONObject(row)
                LiveLine(entry.getString("kind"), entry.getLong("start_frame"), entry.getLong("end_frame"), entry.getString("text"))
            }.getOrNull()
        })
    }
    companion object { const val FILE = "live-transcript-v1.jsonl" }
}
