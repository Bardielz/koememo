package dev.koememo.phone.playback.infrastructure

import android.media.MediaMetadataRetriever
import dev.koememo.phone.playback.domain.AudioTrack
import dev.koememo.phone.playback.domain.SessionPlayback
import dev.koememo.phone.sessions.infrastructure.WatchRecordingRun
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.sessions.domain.AudioSession
import dev.koememo.phone.sessions.infrastructure.localSegments
import dev.koememo.phone.sync.infrastructure.SyncCatalogFile
import dev.koememo.sync.PlaybackSpan
import dev.koememo.sync.sha256
import dev.koememo.sync.TimelineJournal
import java.io.File

internal fun firstVerifiedWatchTrack(dir: File, run: WatchRecordingRun): AudioTrack? {
    val hashes = SyncCatalogFile.read(dir)?.hashes ?: return null
    val files = localSegments(dir).associateBy { it.name }
    for (name in run.files) {
        val file = files[name] ?: continue
        val expected = hashes[name] ?: continue
        if (file.sha256() == expected) return AudioTrack(file, null, null)
    }
    return null
}

internal fun loadSessionPlayback(dir: File, run: WatchRecordingRun? = null): SessionPlayback {
    val session = if (run != null || File(dir, TimelineJournal.FILE).exists() || File(dir, SyncCatalogFile.FILE).exists())
        loadAudioSession(dir, run = run) else null
    return sessionPlayback(dir, session)
}

internal fun sessionPlayback(dir: File, session: AudioSession?): SessionPlayback {
    val tracks = session?.clips?.filterNot { it.hashMismatch }?.map { track(it.file, it.span) }
        ?: localSegments(dir).map { track(it, null) }
    val notes = buildList {
        if (tracks.size > 1 && tracks.any { it.span == null }) add("缺少完整录制时间，部分先后顺序无法确认。")
        if (session?.clips?.any { it.hashMismatch } == true) add("部分原音校验失败，已跳过。")
        if ((session?.missing ?: 0) > 0 || session?.catalog?.hashes?.keys.orEmpty().any { key -> tracks.none { it.file.name == key } })
            add("部分原音尚不可用。")
        if ((session?.omittedUs ?: 0) > 0) add("回听会跳过已省略的静音。")
    }
    return SessionPlayback(tracks, notes.joinToString("\n"))
}

private fun track(file: File, span: PlaybackSpan?): AudioTrack {
    val ms = runCatching {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(file.path)
            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } finally { reader.release() }
    }.getOrNull()?.takeIf { it > 0 } ?: span?.let { (it.endUs - it.startUs) / 1000 }?.takeIf { it > 0 }
    return AudioTrack(file, ms, span)
}
