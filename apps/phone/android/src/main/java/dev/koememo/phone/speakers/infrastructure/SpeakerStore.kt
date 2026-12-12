package dev.koememo.phone.speakers.infrastructure

import dev.koememo.phone.sessions.infrastructure.scopedKey
import android.content.Context
import android.util.AtomicFile
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.speakers.domain.SpeakerProfiles
import dev.koememo.phone.speakers.domain.SpeakerTurn
import dev.koememo.phone.transcription.infrastructure.offline.readJson
import dev.koememo.phone.transcription.infrastructure.offline.writeJson
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal class SpeakerStore(context: Context, directory: File, method: SpeakerMethod = SpeakerMethod.DEFAULT, run: String? = null) {
    private val root = File(context.filesDir, "audio").canonicalFile.toPath()
    private val path = directory.canonicalFile.toPath().also { require(it != root && it.startsWith(root)) }
    private val folder = File(File(context.filesDir, method.storeRoot), scopedKey(root.relativize(path).toString(), run))
    private val report = AtomicFile(File(folder, "analysis.json"))
    private val pending = AtomicFile(File(folder, "window.json"))
    private val aliases = AtomicFile(File(folder, "names.json"))

    fun analysis() = readJson(report) { JSONObject().put("clips", JSONObject()).put("voices", JSONArray()) }
    fun names() = readJson(aliases, ::JSONObject)
    fun rename(id: Int, name: String) = synchronized(aliasLock) {
        require(id > 0)
        val names = names()
        if (name.isBlank()) names.remove(id.toString()) else names.put(id.toString(), name.trim().take(64))
        writeJson(aliases, names)
    }

    fun partial(data: JSONObject, clip: SessionClip): JSONObject? =
        readJson(pending, ::JSONObject).takeIf { !clip.hashMismatch && it.optString("hash") == clip.hash &&
            it.optString("file") == clip.file.name && it.optLong("revision", -1) == data.optLong("revision") }

    fun checkpoint(data: JSONObject, clip: SessionClip, endMs: Int, turns: List<SpeakerTurn>, profiles: SpeakerProfiles) {
        writeJson(pending, JSONObject().put("hash", clip.hash).put("file", clip.file.name)
            .put("revision", data.optLong("revision")).put("endMs", endMs)
            .put("turns", encodeTurns(turns)).put("voices", encodeVoices(profiles)))
    }

    fun save(data: JSONObject, clip: SessionClip, turns: List<SpeakerTurn>, profiles: SpeakerProfiles) {
        data.getJSONObject("clips").put(clip.file.name, JSONObject().put("hash", clip.hash).put("turns", encodeTurns(turns)))
        data.put("voices", encodeVoices(profiles)).put("revision", data.optLong("revision") + 1)
        writeJson(report, data)
        pending.delete()
    }

    companion object {
        private val aliasLock = Any()
        fun display(id: Int, names: JSONObject): String = if (id == 0) "待确认"
            else names.optString(id.toString()).ifBlank { "发言人 $id" }
        fun profiles(data: JSONObject): SpeakerProfiles {
            val list = data.getJSONArray("voices")
            return SpeakerProfiles(MutableList(list.length()) { i ->
                val v = list.getJSONArray(i)
                FloatArray(v.length()) { v.getDouble(it).toFloat() }
            })
        }
        fun turns(data: JSONObject, clip: SessionClip): List<SpeakerTurn>? {
            val saved = data.getJSONObject("clips").optJSONObject(clip.file.name)
                ?.takeIf { !clip.hashMismatch && it.optString("hash") == clip.hash } ?: return null
            return decodeTurns(saved)
        }
        private fun encodeTurns(turns: List<SpeakerTurn>) = JSONArray().apply {
            turns.forEach { put(JSONArray().put(it.start).put(it.end).put(it.id)) }
        }
        private fun encodeVoices(profiles: SpeakerProfiles) = JSONArray().apply {
            for (v in profiles.voices) put(JSONArray().apply { v.forEach { put(it.toDouble()) } })
        }
        fun decodeTurns(saved: JSONObject): List<SpeakerTurn> {
            val list = saved.getJSONArray("turns")
            return List(list.length()) { i ->
                val t = list.getJSONArray(i)
                SpeakerTurn(t.getInt(0), t.getInt(1), t.getInt(2))
            }
        }
        fun label(turns: List<SpeakerTurn>, start: Int, end: Int, names: JSONObject): String {
            val ids = turns.filter { it.end > start && it.start < end }.map { it.id }.distinct()
            val text = ids.joinToString("、") { display(it, names) }
            return when (ids.size) {
                0 -> "发言人待确认"
                1 -> text
                else -> "本段含多种声音 · $text"
            }
        }
    }
}
