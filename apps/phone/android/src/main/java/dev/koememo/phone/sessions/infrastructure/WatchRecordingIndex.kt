package dev.koememo.phone.sessions.infrastructure

import dev.koememo.sync.TimelineJournal
import java.io.File
import java.time.Instant
import java.time.ZoneId
import org.json.JSONObject

/** The watch can append many independent recordings to one archive over several days. */
internal data class WatchRecordingRun(val id: String, val wallMs: Long, val files: Set<String>) {
    fun startedAt(zone: ZoneId = ZoneId.systemDefault()) = Instant.ofEpochMilli(wallMs).atZone(zone).toLocalDateTime()
}

internal data class WatchRunAvailability(val run: WatchRecordingRun, val received: Int)
internal data class WatchRecordingListing(val entries: List<WatchRunAvailability>, val needsArchive: Boolean)

internal fun watchRecordingListing(runs: List<WatchRecordingRun>, localNames: Set<String>): WatchRecordingListing {
    val remaining = localNames.toMutableSet()
    val entries = runs.map { run ->
        remaining.removeAll(run.files)
        WatchRunAvailability(run, run.files.count(localNames::contains))
    }
    return WatchRecordingListing(entries, entries.isEmpty() || remaining.isNotEmpty())
}

/** Reuse the library's run index when opening its reader. Atomic timeline replacements invalidate it. */
internal class WatchRecordingIndex {
    private data class Snapshot(val modified: Long, val bytes: Long, val runs: List<WatchRecordingRun>)
    private companion object {
        val snapshots = java.util.Collections.synchronizedMap(object : LinkedHashMap<File, Snapshot>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<File, Snapshot>?) = size > 24
        })
    }

    fun runs(directory: File): List<WatchRecordingRun> {
        val file = File(directory, TimelineJournal.FILE)
        if (!file.isFile) return emptyList()
        val modified = file.lastModified()
        val bytes = file.length()
        snapshots.get(file)?.takeIf { it.modified == modified && it.bytes == bytes }?.let { return it.runs }
        val runs = runCatching {
            val starts = linkedMapOf<String, Long>()
            val names = mutableMapOf<String, MutableSet<String>>()
            file.forEachLine { line ->
                val event = JSONObject(line)
                val id = event.optString("run")
                if (id.isNotBlank()) when (event.optString("event")) {
                    "run_started" -> event.optLong("wall_ms").takeIf { it > 0 }?.let { starts[id] = it }
                    "segment_closed" -> names.getOrPut(id) { linkedSetOf() }.add(event.getString("file"))
                }
            }
            starts.mapNotNull { (id, wallMs) -> names[id]?.let { WatchRecordingRun(id, wallMs, it) } }
        }.getOrElse { return emptyList() }
        snapshots.put(file, Snapshot(modified, bytes, runs))
        return runs
    }
}
