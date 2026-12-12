package dev.koememo.recovery

import io.github.bardielz.fieldsignalkit.recovery.AudioScanner
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest

/** Host policy for the two on-disk recording layouts. Never run against incoming sync files. */
object RecordingRecovery {
    private val name = Regex("""run-([a-f0-9]{8})-([0-9]{4,})\.(aac|ogg)""")
    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val b = ByteArray(65536)
            while (true) {
                val n = input.read(b)
                if (n < 0) break
                hash.update(b, 0, n)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    // A torn last event cannot be joined to the next JSON object. Keep the damaged bytes.
    private fun separateTail(journal: File) {
        RandomAccessFile(journal, "rw").use { f ->
            val size = f.length()
            if (size == 0L) return
            f.seek(size - 1)
            if (f.read() == 10) return
            val b = ByteArray(minOf(65536L, size).toInt())
            f.seek(size - b.size)
            f.readFully(b)
            val from = b.indexOfLast { it == 10.toByte() } + 1
            check(from > 0 || b.size.toLong() == size)
            val tail = b.copyOfRange(from, b.size)
            if (runCatching { JSONObject(String(tail, Charsets.UTF_8)) }.isFailure) {
                val backup = File.createTempFile("torn-", ".part", journal.parentFile)
                FileOutputStream(backup).use { it.write(tail); it.fd.sync() }
                f.setLength(size - tail.size)
            } else f.write(10)
            f.fd.sync()
        }
    }

    /** Snapshot candidates before checking idle. New recordings always use a fresh run identifier.
     * Use the same monitor as the journal writer for commit, never for scanning media. */
    @Synchronized fun reconcile(journal: File, staging: File? = null, lock: Any = this,
                                idle: () -> Boolean): Int {
        val dir = requireNotNull(journal.parentFile)
        if (!journal.isFile) return 0
        val files = (staging?.listFiles().orEmpty().toList() + dir.listFiles().orEmpty())
            .filter { it.isFile && name.matches(it.name) }.distinctBy { it.name }.sortedBy { it.name }
        if (files.isEmpty() || !idle()) return 0
        val started = mutableMapOf<String, JSONObject>()
        val closed = mutableMapOf<String, JSONObject>()
        journal.forEachLine { line ->
            if ("run_started" in line || "segment_closed" in line) {
                val e = runCatching { JSONObject(line) }.getOrNull() ?: return@forEachLine
                when (e.optString("event")) {
                    "run_started" -> started[e.optString("run")] = e
                    "segment_closed" -> closed[e.optString("file")] = e
                }
            }
        }
        var recovered = 0
        for (source in files) {
            if (source.name in closed || source.length() !in 1..67108864L) continue
            val (_, id, seq, ext) = name.matchEntire(source.name)!!.groupValues
            val run = if (staging == null) "run-$id" else id
            val info = started[run] ?: continue
            val number = seq.toIntOrNull() ?: continue
            if (number !in 1..9999 || info.optLong("wall_ms") <= 0 || !info.has("elapsed_ms")) continue
            if (info.optInt("sample_rate") !in 8000..192000) continue
            if (info.has("encoding") && info.optString("encoding") != (if (ext == "aac") "AAC" else "OPUS")) continue
            val prior = closed.values.filter { it.optString("run") == run }
            if (prior.size != number - 1 || (1 until number).any {
                closed["run-$id-" + it.toString().padStart(4, '0') + ".$ext"]?.optString("run") != run
            }) continue
            val previous = closed["run-$id-" + (number - 1).toString().padStart(4, '0') + ".$ext"]
            val start = if (number == 1) 0L else previous?.optLong("end_pts_us", -1) ?: continue
            if (start < 0) continue
            val prefix = (if (ext == "aac") AudioScanner.adts(source) else AudioScanner.opus(source)) ?: continue
            if (ext == "aac" && (prefix.rate != info.optInt("sample_rate") ||
                    prefix.channels != info.optInt("channels", 1))) continue
            val target = File(dir, source.name)
            val temp = File.createTempFile("recover-", ".part", dir)
            try {
                val sha = prefix.copyTo(source, temp)
                if (digest(temp) != sha) continue
                val checked = if (ext == "aac") AudioScanner.adts(temp) else AudioScanner.opus(temp)
                if (checked?.complete != true || checked.samples != prefix.samples) continue
                val event = JSONObject().put("event", "segment_closed").put("run", run)
                    .put("file", target.name).put("bytes", prefix.bytes).put("sha256", sha)
                    .put("playback_start_us", start).put("end_pts_us", Math.addExact(start, prefix.durationUs))
                    .put("recovered", true).put("estimated_pts", true).put("source_bytes", source.length())
                val same = target.exists() && digest(target) == sha
                synchronized(lock) {
                    if (!idle()) return recovered
                    if (!target.exists()) {
                        Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE)
                    } else if (!same) {
                        // Preserve the original inode before replacing a torn in-place watch tail.
                        if (source != target || prefix.complete) return recovered
                        val backup = File(dir, target.name + ".original")
                        if (!backup.exists()) Files.createLink(backup.toPath(), target.toPath())
                        check(Files.isSameFile(backup.toPath(), target.toPath()))
                        Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE)
                    }
                    separateTail(journal)
                    FileOutputStream(journal, true).use {
                        it.write((event.toString() + "\n").toByteArray())
                        it.fd.sync()
                    }
                }
                closed[target.name] = event
                recovered++
            } finally { temp.delete() }
        }
        return recovered
    }
}
