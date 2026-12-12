package dev.koememo.phone.transcription.infrastructure.offline

import android.util.AtomicFile
import dev.koememo.phone.transcription.infrastructure.lab.stableDigest
import io.github.bardielz.fieldsignalkit.runtime.Coverage
import io.github.bardielz.fieldsignalkit.runtime.TaskState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The durable unit is a named source file. The matching transcript holds its exact window offsets. */
internal class TaskLedger(root: File, scope: String, model: String, private val token: String) {
    private val file = AtomicFile(File(root, "processing-v1/" + stableDigest("$scope/$model") + ".json"))
    val expected = linkedSetOf<String>()
    val confirmed = linkedSetOf<String>()
    val failed = linkedSetOf<String>()
    private val results = JSONObject()
    var sealed = false
    val coverage get() = Coverage(expected, confirmed, failed, sealed)

    /** Only reopen the exact completed request, never a replaced task or an unrelated run. */
    fun hasLateAudio(files: Set<String>): Boolean {
        if (!file.baseFile.isFile) return false
        return runCatching {
            val saved = JSONObject(file.baseFile.readText())
            val done = saved.getJSONObject("confirmed")
            saved.getString("token") == token && saved.getString("state") == TaskState.COMPLETE.name &&
                files.any { !done.has(it) }
        }.getOrDefault(false)
    }
    fun confirm(name: String, hash: String, snapshot: JSONObject) {
        check(snapshot.optBoolean("complete"))
        val windows = snapshot.getJSONArray("windows")
        results.put(name, JSONObject().put("sha256", hash).put("windows", windows.length())
            .put("speech", (0 until windows.length()).any { windows.getJSONObject(it).optString("text").isNotBlank() }))
        confirmed.add(name)
    }
    fun save(state: TaskState, message: String?) {
        writeJson(file, JSONObject().put("token", token).put("state", state.name).put("sealed", sealed)
            .put("expected", JSONArray(expected)).put("confirmed", results).put("missing", JSONArray(coverage.missing))
            .put("failed", JSONArray(failed)).put("detail", message?.take(256)))
    }
}
