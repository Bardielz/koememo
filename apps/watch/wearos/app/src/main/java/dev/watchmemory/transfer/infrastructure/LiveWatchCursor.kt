package dev.watchmemory.transfer.infrastructure

import dev.watchmemory.recording.application.RecordingPlan
import dev.watchmemory.recording.domain.RecordingEncoding
import dev.watchmemory.recording.infrastructure.storage.ClosedSegment
import dev.watchmemory.transfer.LiveAudio
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class LiveWatchRun(val plan: RecordingPlan, val directory: File, val owner: String?) {
    val sealed = ConcurrentHashMap<String, ClosedSegment>()
    @Volatile var firstFrame = 0L
    @Volatile var ended = false
    @Volatile var failed = false
}

/** Mirrors bytes already written by the watch encoder, including its native container. */
internal class LiveWatchCursor {
    private var index = 1
    private var offset = 0L
    fun next(run: LiveWatchRun, output: DataOutputStream): Boolean {
        val ext = if (run.plan.configuration.encoding == RecordingEncoding.AAC) "aac" else "ogg"
        val name = String.format(Locale.ROOT, "%s-%04d.%s", run.plan.runId, index, ext)
        val file = File(run.directory, name)
        // Reading the completion flag first makes the final flush and seal visible.
        val ended = run.ended
        val seal = run.sealed[name]
        val available = (seal?.bytes ?: file.length()) - offset
        if (available > 0) {
            val buffer = ByteArray(minOf(available, LiveAudio.MAX_CHUNK.toLong()).toInt())
            RandomAccessFile(file, "r").use { it.seek(offset); it.readFully(buffer) }
            output.writeByte(LiveAudio.DATA)
            output.writeUTF(name)
            output.writeInt(buffer.size)
            output.write(buffer)
            offset += buffer.size
        } else if (seal != null) {
            output.writeByte(LiveAudio.SEAL)
            output.writeUTF(name)
            output.writeLong(seal.bytes)
            output.writeUTF(seal.sha256)
            offset = 0
            index++
        } else if (ended) {
            output.writeByte(if (run.failed || offset != 0L) LiveAudio.FAILED else LiveAudio.END)
            return false
        } else output.writeByte(LiveAudio.WAIT)
        return true
    }
}
