package dev.watchmemory.recording.infrastructure.storage

import android.content.Context
import android.os.SystemClock
import dev.watchmemory.recording.application.*
import dev.watchmemory.recording.domain.SessionId
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class FileRecordingRepository(context: Context) : RecordingRepository {
    private val prefs = context.getSharedPreferences("recording", Context.MODE_PRIVATE)
    val journals = dev.koememo.sync.SegmentJournal(File(context.cacheDir, "journal-index"))
    private val root = File(context.filesDir, "recordings")
    override fun load() = SavedRecording(prefs.getString("session", null), prefs.getBoolean("recording", false), prefs.getString("status", "准备记录") ?: "准备记录")
    override fun save(value: SavedRecording) {
        val edit = prefs.edit().putBoolean("recording", value.recording).putString("status", value.status)
        if (value.sessionId == null) edit.remove("session") else edit.putString("session", value.sessionId)
        check(edit.commit()) { "Cannot persist recording session" }
    }
    override fun createSession() = SessionId(SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "-" + UUID.randomUUID().toString().take(8))
    fun directory(id: SessionId) = File(root, id.value)
    override fun prepare(id: SessionId) { val file = directory(id); check(file.isDirectory || file.mkdirs()) { "Cannot create recording directory" } }
    @Synchronized override fun append(id: SessionId, event: String, fields: Map<String, Any>) {
        val data = JSONObject().put("event", event).put("wall_ms", System.currentTimeMillis()).put("elapsed_ms", SystemClock.elapsedRealtime())
        fields.forEach { (key, value) -> data.put(key, value) }
        val journal = File(directory(id), "events.jsonl")
        val eventBytes = (data.toString() + "\n").toByteArray(Charsets.UTF_8)
        FileOutputStream(journal, true).use {
            it.write(eventBytes)
            journals.appended(journal, eventBytes.size)
            if (event == "run_started" || event == "segment_closed") it.fd.sync()
        }
    }
    // Frequent catalog requests must not re-parse every past sensor journal.
    private val scanned = mutableMapOf<File, Pair<Long, Long>>()
    fun recoverTails(idle: () -> Boolean) = synchronized(scanned) {
        for (dir in root.listFiles().orEmpty()) {
            if (!idle()) return
            val journal = File(dir, "events.jsonl")
            val stamp = journal.lastModified() to journal.length()
            if (scanned[dir] == stamp) continue
            runCatching {
                // Only unindexed media can be an orphaned tail. Avoid scanning the same
                // sensor log again on every ordinary stop.
                if (journal.isFile) {
                    val closed = journals.snapshot(journal).segments.mapTo(hashSetOf()) { it.name }
                    val candidates = dir.list()
                    if (candidates == null || candidates.any { (it.endsWith(".aac") || it.endsWith(".ogg")) && it !in closed })
                        dev.koememo.recovery.RecordingRecovery.reconcile(journal, lock = this, idle = idle)
                }
                if (idle()) scanned[dir] = stamp
            }.onFailure { android.util.Log.w("RecordingRecovery", "Watch tail pending", it) }
        }
    }
    override fun library(): RecordingLibrary {
        val files = root.walkTopDown().filter { it.isFile && it.extension in setOf("aac", "ogg") }.toList()
        return RecordingLibrary(files.size, files.sumOf { it.length() }, files.maxByOrNull { it.lastModified() }?.absolutePath)
    }
}
