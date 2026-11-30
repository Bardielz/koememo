package dev.koememo.phone.transcription.infrastructure

import android.util.AtomicFile
import dev.koememo.phone.transcription.domain.ActionSource
import dev.koememo.phone.transcription.domain.SessionActionItem
import dev.koememo.phone.transcription.infrastructure.offline.readJson
import dev.koememo.phone.transcription.infrastructure.offline.writeJson
import java.io.File
import org.json.JSONObject

internal class ActionItemStore(directory: File) {
    private val file = AtomicFile(File(directory, "action-items-v1.json"))
    private companion object { val lock = Any() }

    fun list(candidates: List<SessionActionItem>): List<SessionActionItem> = synchronized(lock) {
        val data = readJson(file, ::JSONObject)
        val saved = data.keys().asSequence().map { key ->
            val j = data.getJSONObject(key)
            val source = ActionSource(j.getString("file"), j.getString("hash"), j.getInt("offset"),
                if (j.has("wall")) j.getLong("wall") else null, j.getString("quote"), j.getString("speaker"))
            SessionActionItem(source, j.getString("title"), j.getString("owner"), j.getString("due"),
                j.getBoolean("confirmed"), j.getBoolean("dismissed"))
        }.toList()
        (saved + candidates).distinctBy { it.key }.filterNot { it.dismissed }
            .sortedWith(compareByDescending<SessionActionItem> { it.confirmed }.thenBy { it.source.wallMs }
                .thenBy { it.source.file }.thenBy { it.source.offsetMs })
    }

    fun save(item: SessionActionItem) = synchronized(lock) {
        val data = readJson(file, ::JSONObject)
        val s = item.source
        data.put(item.key, JSONObject().put("file", s.file).put("hash", s.hash).put("offset", s.offsetMs)
            .put("wall", s.wallMs).put("quote", s.quote).put("speaker", s.speaker).put("title", item.title)
            .put("owner", item.owner).put("due", item.due).put("confirmed", item.confirmed).put("dismissed", item.dismissed))
        writeJson(file, data)
    }
}
