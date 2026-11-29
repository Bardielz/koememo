package dev.koememo.phone.transcription.infrastructure

import android.util.AtomicFile
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.phone.transcription.infrastructure.offline.readJson
import dev.koememo.phone.transcription.infrastructure.offline.writeJson
import java.io.File
import org.json.JSONObject

/** Reversible overlays. Never rewrite the recorder's append-only journal or an ASR checkpoint. */
internal class CaptionNotes(directory: File) {
    private val file = AtomicFile(File(directory, "caption-notes-v1.json"))
    fun read() = synchronized(lock) { readJson(file, ::JSONObject) }
    fun update(line: LiveLine, field: String, value: String?) = synchronized(lock) {
        val notes = read()
        val key = key(line)
        val row = notes.optJSONObject(key) ?: JSONObject()
        if (value == null) row.remove(field) else row.put(field, value)
        if (row.length() == 0) notes.remove(key) else notes.put(key, row)
        writeJson(file, notes)
    }
    companion object {
        private val lock = Any()
        fun key(line: LiveLine) = "${line.kind}:${line.start}:${line.end}:${line.text}"
    }
}
