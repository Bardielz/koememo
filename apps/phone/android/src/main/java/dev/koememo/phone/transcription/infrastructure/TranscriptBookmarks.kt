package dev.koememo.phone.transcription.infrastructure

import android.content.Context
import dev.koememo.phone.transcription.domain.ParagraphBookmark
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Session and single-file readers share bookmarks, scoped to their own audio. */
internal class TranscriptBookmarks(context: Context, target: File, watchRun: String? = null) {
    private val prefs = context.getSharedPreferences("transcript-bookmarks-v1", Context.MODE_PRIVATE)
    private val file = target.takeIf { it.isFile }?.name
    private val directory = (if (target.isDirectory) target else target.parentFile!!).canonicalFile
        .relativeTo(File(context.filesDir, "audio").canonicalFile).invariantSeparatorsPath
        .let { path -> if (watchRun == null) path else "$path#run:$watchRun" }

    private fun all(): List<ParagraphBookmark> {
        val values = JSONArray(prefs.getString(directory, "[]"))
        return (0 until values.length()).map { i ->
            val item = values.getJSONObject(i)
            ParagraphBookmark(item.getString("key"), item.opt("file") as? String, item.opt("hash") as? String,
                (item.opt("ms") as? Number)?.toInt(), item.getString("excerpt"))
        }
    }

    fun read(): List<ParagraphBookmark> = synchronized(lock) { all().filter { file == null || it.file == file } }

    fun update(add: ParagraphBookmark? = null, remove: Set<String> = emptySet()) = synchronized(lock) {
        val retained = all().filterNot { it.key in remove || it.key == add?.key } + listOfNotNull(add)
        val editor = prefs.edit()
        if (retained.isEmpty()) editor.remove(directory) else {
            val array = JSONArray()
            for (mark in retained) array.put(JSONObject().put("key", mark.key).put("file", mark.file)
                .put("hash", mark.hash).put("ms", mark.mediaMs).put("excerpt", mark.excerpt))
            editor.putString(directory, array.toString())
        }
        editor.apply()
    }

    private companion object { val lock = Any() }
}
