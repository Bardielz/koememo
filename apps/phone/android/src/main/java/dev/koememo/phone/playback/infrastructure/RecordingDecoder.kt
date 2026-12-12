package dev.koememo.phone.playback.infrastructure

import dev.koememo.sync.sha256
import io.github.bardielz.fieldsignalkit.media.android.MediaTracks
import java.io.File

internal object RecordingDecoder {
    fun read(file: File, expectedHash: String, blockMs: Int = 15000, finished: () -> Boolean = { false },
             resumeFrame16k: Long = 0, onStartFrame: (Long) -> Unit = {},
             consume: (FloatArray, Int, Int) -> Unit) {
        // Read the same open file that was verified even if synchronization replaces the path.
        file.inputStream().use { source ->
            check(source.sha256() == expectedHash) { "音频已更换，请重试" }
            source.channel.position(0)
            MediaTracks.decodeMono(source.fd, blockMs = blockMs, rawAdts = file.extension.equals("aac", true),
                oggOpus = file.extension.equals("ogg", true), cancelled = finished, resumeFrame16k = resumeFrame16k,
                onStartFrame = onStartFrame) { samples, rate, size, _ -> consume(samples, rate, size) }
        }
    }
}
