package dev.koememo.phone.sessions.infrastructure

import android.content.Context
import dev.koememo.phone.transcription.domain.RecordingOverview
import dev.koememo.phone.transcription.domain.keywordForms
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal data class SavedOverview(val value: RecordingOverview, val sampled: Boolean, val sourceDigest: String)

/** Names are local to this phone. The source directory remains the recording identity. */
internal class RecordingNames(context: Context) {
    private val root = File(context.filesDir, "audio")
    private val preferences = context.getSharedPreferences("recording_names", Context.MODE_PRIVATE)
    val overviews = context.getSharedPreferences("recording_overviews_v1", Context.MODE_PRIVATE)

    private fun key(directory: File, run: String?): String {
        val path = if (directory.startsWith(root)) directory.relativeTo(root)
            else directory.canonicalFile.relativeTo(root.canonicalFile)
        return if (run == null) path.invariantSeparatorsPath else "${path.invariantSeparatorsPath}#${run}"
    }

    fun manualName(directory: File, run: String? = null): String? = preferences.getString(key(directory, run), null)

    fun get(directory: File, run: String? = null): String? =
        manualName(directory, run) ?: overview(directory, run)?.value?.title

    fun overview(directory: File, run: String?): SavedOverview? {
        val raw = overviews.getString(key(directory, run), null) ?: return null
        return runCatching {
            val record = JSONObject(raw)
            val tags = record.getJSONArray("keywords")
            val words = List(tags.length(), tags::getString)
            val value = RecordingOverview(record.getString("title"), words, record.getString("summary"),
                keywordForms(record.optJSONObject("keyword_forms"), words))
            SavedOverview(value, record.getBoolean("sampled"), record.getString("digest"))
        }.getOrNull()
    }

    private companion object { val revisions = Any() }
    fun revision(directory: File, run: String?) = overviews.getLong("revision:" + key(directory, run), 0)
    fun invalidate(directory: File, run: String?) = synchronized(revisions) {
        val id = key(directory, run)
        overviews.edit().remove(id).putLong("revision:" + id, revision(directory, run) + 1).apply()
    }

    fun saveOverview(directory: File, run: String?, result: SavedOverview,
                     expected: Long = revision(directory, run)) = synchronized(revisions) {
        if (revision(directory, run) != expected) return@synchronized
        val record = JSONObject().put("title", result.value.title).put("keywords", JSONArray(result.value.keywords))
            .put("summary", result.value.summary).put("sampled", result.sampled).put("digest", result.sourceDigest)
        if (result.value.keywordForms.isNotEmpty()) record.put("keyword_forms", JSONObject(result.value.keywordForms))
        check(overviews.edit().putString(key(directory, run), record.toString()).commit())
    }

    fun save(directory: File, text: String, run: String? = null) {
        val name = text.trim().takeIf { it.isNotEmpty() }
        preferences.edit().putString(key(directory, run), name).apply()
    }
}
