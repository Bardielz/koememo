package dev.koememo.phone

import dev.koememo.sync.MarkPosition
import dev.koememo.sync.TimelineJournal
import dev.koememo.sync.sha256
import org.json.JSONObject
import java.io.File

internal fun File.isPhoneSession() = parentFile?.name == PhoneRecordingService.SOURCE

internal fun sourceName(dir: File): String {
    if (!dir.isPhoneSession()) return "手表"
    return runCatching {
        File(dir, TimelineJournal.FILE).bufferedReader().use {
            JSONObject(it.readLine()).optString("input_label").ifBlank { "手机" }
        }
    }.getOrDefault("手机")
}

internal data class AlignedRecording(val file: File, val offsetMs: Int, val hash: String, val wallMs: Long)
internal data class AlignedSources(val currentMs: Long, val matches: List<AlignedRecording>)

internal fun alignedSources(root: File, currentFile: File, offsetMs: Int): AlignedSources {
    val dir = requireNotNull(currentFile.parentFile)
    val runs = directoryTimeline(dir)
    val source = runs.firstOrNull { run -> run.spans.any { it.file == currentFile.name } }
    val wall = source?.timeAt(currentFile.name, offsetMs.toLong())
    check(source != null && wall != null) { "当前原音缺少可用的采集时间戳" }
    check(source.spans.first { it.file == currentFile.name }.hash == currentFile.sha256()) { "当前原音校验失败" }
    val matches = mutableListOf<AlignedRecording>()
    val sourceStarts = source.audibleStarts().filter { it > wall }
    for (node in root.listFiles().orEmpty()) {
        if (!node.isDirectory || (node.name == PhoneRecordingService.SOURCE) == dir.isPhoneSession()) continue
        for (other in node.listFiles().orEmpty()) {
            if (!other.isDirectory) continue
            val otherRuns = runCatching { directoryTimeline(other) }.getOrNull() ?: continue
            for (run in otherRuns) {
                // A new shared interval can start when either track starts a file or resumes after silence.
                val starts = (sourceStarts + run.audibleStarts().filter { it > wall }).distinct().sorted()
                val times = sequenceOf(wall) + starts.asSequence().flatMap { sequenceOf(it, it + 1) }
                for (at in times) {
                    val pos = run.locateWall(at) as? MarkPosition.Audio ?: continue
                    val here = if (at == wall) currentFile else {
                        val back = source.locateWall(at) as? MarkPosition.Audio ?: continue
                        File(dir, back.file)
                    }
                    val audio = File(other, pos.file)
                    if (here.isFile && audio.isFile) {
                        matches.add(AlignedRecording(audio, pos.offsetMs, pos.hash, at))
                        break
                    }
                }
            }
        }
    }
    return AlignedSources(wall, matches.sortedBy { it.wallMs })
}
