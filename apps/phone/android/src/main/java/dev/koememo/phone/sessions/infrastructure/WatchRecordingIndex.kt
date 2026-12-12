package dev.koememo.phone.sessions.infrastructure

import dev.koememo.sync.TimelineJournal
import dev.koememo.phone.sessions.domain.RecordingInterval
import dev.koememo.phone.sessions.domain.archiveDays
import java.io.File
import java.time.Instant
import java.time.ZoneId
import org.json.JSONObject

/** The watch can append many independent recordings to one archive over several days. */
internal data class WatchRecordingRun(val id: String, val wallMs: Long, val files: Set<String>, val endMs: Long? = null,
                                      val interrupted: Boolean = false) {
    fun startedAt(zone: ZoneId = ZoneId.systemDefault()) = Instant.ofEpochMilli(wallMs).atZone(zone).toLocalDateTime()
}

internal data class ArchivedRun(val directory: File, val run: WatchRecordingRun, val day: java.time.LocalDate)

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

    fun archive(node: File, zone: ZoneId = ZoneId.systemDefault()): List<ArchivedRun> {
        val recordings = node.listFiles().orEmpty().filter { it.isDirectory }.flatMap { dir -> runs(dir).map { dir to it } }
        fun interval(run: WatchRecordingRun) = RecordingInterval(run.wallMs, run.endMs)
        val days = archiveDays(recordings.map { interval(it.second) }, zone)
        return recordings.map { (dir, run) -> ArchivedRun(dir, run, days.getValue(interval(run))) }
            .sortedBy { it.run.wallMs }
    }

    fun runs(directory: File): List<WatchRecordingRun> {
        val file = File(directory, TimelineJournal.FILE)
        if (!file.isFile) return emptyList()
        val modified = file.lastModified()
        val bytes = file.length()
        snapshots.get(file)?.takeIf { it.modified == modified && it.bytes == bytes }?.let { return it.runs }
        val runs = runCatching {
            val starts = linkedMapOf<String, Long>()
            val ends = mutableMapOf<String, Long>()
            val interrupted = mutableSetOf<String>()
            var active: String? = null
            val names = mutableMapOf<String, MutableSet<String>>()
            file.forEachLine { line ->
                val event = JSONObject(line)
                val id = event.optString("run")
                when (event.optString("event")) {
                    "run_started" -> {
                        active = id.takeIf { it.isNotBlank() }
                        if (id.isNotBlank()) event.optLong("wall_ms").takeIf { it > 0 }?.let { starts[id] = it }
                    }
                    "segment_closed" -> if (id.isNotBlank()) names.getOrPut(id) { linkedSetOf() }.add(event.getString("file"))
                    "unclean_restart" -> {
                        active?.let(interrupted::add)
                        active = null
                    }
                    "run_stopped", "error" -> {
                        active?.let { run -> event.optLong("wall_ms").takeIf { it >= (starts[run] ?: Long.MAX_VALUE) }?.let { ends[run] = it } }
                        active = null
                    }
                }
            }
            starts.mapNotNull { (id, wallMs) -> names[id]?.let { WatchRecordingRun(id, wallMs, it, ends[id], id in interrupted) } }
        }.getOrElse { return emptyList() }
        snapshots.put(file, Snapshot(modified, bytes, runs))
        return runs
    }
}
