package dev.koememo.phone

import dev.koememo.phone.sessions.infrastructure.alignedSources
import dev.koememo.sync.TimelineJournal
import dev.koememo.sync.sha256
import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AlignedRecordingsTest {
    private val wall = 1_700_000_000_000L
    private fun track(dir: File, bootMs: Long, wallMs: Long, omit: Boolean): File {
        dir.mkdirs()
        val audio = File(dir, "run-abc-0001.aac").apply { writeText(dir.path) }
        fun row(type: String, vararg fields: Pair<String, Any>) =
            JSONObject(mapOf("event" to type, *fields)).toString()
        val rows = buildList {
            add(row("run_started", "run" to "abc", "sample_rate" to 16000, "elapsed_ms" to bootMs, "wall_ms" to wallMs))
            add(row("audio_configuration", "audio_frame_position" to 0, "audio_boottime_ns" to bootMs * 1_000_000))
            if (omit) {
                add(row("quiet_gate", "action" to "pause", "captured_samples" to 32000, "held_samples" to 0, "replay_samples" to 0))
                add(row("quiet_gate", "action" to "resume", "captured_samples" to 80000, "held_samples" to 48000, "replay_samples" to 0))
            }
            add(row("audio_configuration", "capture_end_samples" to 160000))
            add(row("segment_closed", "run" to "abc", "file" to audio.name, "sha256" to audio.sha256(),
                "playback_start_us" to 0, "end_pts_us" to if (omit) 7000000 else 10000000))
        }
        File(dir, TimelineJournal.FILE).writeText(rows.joinToString("\n"))
        return audio
    }

    @Test fun mapsBothDirectionsAcrossBootClocksAndOffersTheNextAudibleInstantInsideAFile() {
        val root = Files.createTempDirectory("sources").toFile()
        try {
            val phone = track(File(root, "phone-local/A"), 900000, wall + 1000, false)
            val watch = track(File(root, "ab12/B"), 500, wall, true)
            val fromPhone = alignedSources(root, phone, 500).matches.single()
            assertEquals(watch, fromPhone.file)
            assertEquals(1500, fromPhone.offsetMs)
            val fromWatch = alignedSources(root, watch, 2200).matches.single()
            assertEquals(phone, fromWatch.file)
            assertEquals(4200, fromWatch.offsetMs)
            val afterSilence = alignedSources(root, phone, 2000).matches.single()
            assertEquals(wall + 5000, afterSilence.wallMs)
            assertEquals(2000, afterSilence.offsetMs)
            assertTrue(alignedSources(root, phone, 9500).matches.isEmpty())
            File(watch.parentFile, TimelineJournal.FILE).delete()
            assertTrue(alignedSources(root, phone, 500).matches.isEmpty())
            phone.appendText("changed")
            assertThrows(IllegalStateException::class.java) { alignedSources(root, phone, 500) }
        } finally { root.deleteRecursively() }
    }
}
