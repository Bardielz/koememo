package dev.koememo.phone.sessions.infrastructure

import android.content.Context
import java.io.File

/** Names are local to this phone. The source directory remains the recording identity. */
internal class RecordingNames(context: Context) {
    private val root = File(context.filesDir, "audio")
    private val preferences = context.getSharedPreferences("recording_names", Context.MODE_PRIVATE)

    private fun key(directory: File, run: String?): String {
        val path = if (directory.startsWith(root)) directory.relativeTo(root)
            else directory.canonicalFile.relativeTo(root.canonicalFile)
        return if (run == null) path.invariantSeparatorsPath else "${path.invariantSeparatorsPath}#${run}"
    }

    fun get(directory: File, run: String? = null): String? = preferences.getString(key(directory, run), null)

    fun save(directory: File, text: String, run: String? = null) {
        val name = text.trim().takeIf { it.isNotEmpty() }
        preferences.edit().putString(key(directory, run), name).apply()
    }
}
