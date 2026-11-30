package dev.koememo.phone.sessions.infrastructure

import dev.koememo.phone.sessions.domain.AudioSession
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.sync.infrastructure.SyncCatalogFile
import dev.koememo.sync.sha256
import java.io.File

internal fun File.isAudioSegment() = isFile && extension in setOf("aac", "ogg")

internal fun localSegments(directory: File): List<File> =
    checkNotNull(directory.listFiles()) { "无法读取录音目录" }.filter { it.isAudioSegment() }.sortedBy { it.name }

internal fun loadAudioSession(directory: File, onlyFile: File? = null, run: WatchRecordingRun? = null): AudioSession {
    val result = runCatching { directoryTimeline(directory) }
    val runs = result.getOrDefault(emptyList()).filter { run == null || it.wallMs == run.wallMs }
    val catalog = runCatching { SyncCatalogFile.read(directory) }.getOrNull()?.let {
        if (run == null) it else it.copy(hashes = it.hashes.filterKeys(run.files::contains))
    }
    val spans = runs.flatMap { run -> run.spans.map { span -> span.file to (run to span) } }.toMap()
    val files = (if (onlyFile == null) localSegments(directory)
        else listOf(onlyFile).filter { it.parentFile == directory && it.isAudioSegment() }).filter { run == null || it.name in run.files }.associateBy { it.name }
    val ordered = (spans.keys + files.keys).mapNotNull(files::get)
    val clips = ordered.map { file ->
        val match = spans[file.name]
        val hash = file.sha256()
        val expected = catalog?.hashes?.get(file.name) ?: match?.second?.hash
        val located = match?.takeIf { it.second.hash == hash }
        SessionClip(file, hash, located?.first, located?.second, expected != null && expected != hash)
    }
    return AudioSession(runs, clips, result.isFailure, catalog)
}
