package dev.koememo.phone

import dev.koememo.phone.sessions.infrastructure.WatchRecordingIndex
import dev.koememo.phone.sessions.infrastructure.WatchRecordingRun
import dev.koememo.phone.playback.infrastructure.firstVerifiedWatchTrack
import dev.koememo.phone.sync.infrastructure.SyncCatalogFile
import dev.koememo.sync.Segment
import dev.koememo.sync.sha256
import dev.koememo.phone.sessions.infrastructure.isAudioSegment
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.sessions.infrastructure.watchRecordingListing
import dev.koememo.phone.sessions.presentation.sessionRow
import dev.koememo.sync.TimelineJournal
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WatchRecordingLibraryTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun earlyPlaybackOnlyUsesVerifiedAudioFromTheSelectedRun() {
        val archive = temporary.newFolder("session")
        val files = listOf("other.ogg", "broken.ogg", "ready.ogg").map { name ->
            File(archive, name).apply { writeText(name) }
        }
        SyncCatalogFile.save(archive, files.map { Segment(archive.name, it.name, it.length(), it.sha256()) }, 1)
        files[1].appendText("changed")
        val run = WatchRecordingRun("selected", 1, linkedSetOf("missing.ogg", "broken.ogg", "ready.ogg"))
        assertEquals(files.last(), firstVerifiedWatchTrack(archive, run)?.file)
        files.last().delete()
        assertNull(firstVerifiedWatchTrack(archive, run))
    }

    @Test fun separateRecordingDatesInOneArchiveUpdateOnlyAfterAnAudioFileIsCommitted() {
        val archive = temporary.newFolder("20261120-005346-49f298d3")
        val journal = File(archive, TimelineJournal.FILE)
        val early = File(archive, "run-early-0001.ogg").apply { writeText("earlier audio") }
        val later = File(archive, "run-later-0001.ogg")
        val part = File(archive, later.name + ".hash.part").apply { writeText("incoming") }
        val second = Instant.parse("2026-11-30T05:56:00Z").toEpochMilli()
        journal.writeText("""
            {"event":"run_started","run":"early","sample_rate":16000,"elapsed_ms":1,"wall_ms":1795107227077}
            {"event":"segment_closed","run":"early","file":"${early.name}"}
            {"event":"run_started","run":"later","sample_rate":16000,"elapsed_ms":2,"wall_ms":$second}
            {"event":"segment_closed","run":"later","file":"${later.name}"}
        """.trimIndent())
        val index = WatchRecordingIndex()
        val runs = index.runs(archive)
        fun listing() = watchRecordingListing(index.runs(archive),
            archive.listFiles()!!.filter { it.isAudioSegment() }.mapTo(mutableSetOf()) { it.name })
        assertEquals(listOf(1, 0), listing().entries.map { it.received })
        assertFalse(listing().needsArchive)
        assertTrue(part.renameTo(later))
        assertEquals(listOf(1, 1), listing().entries.map { it.received })
        val row = sessionRow(archive, "Watch", Locale.US, start = runs.last().startedAt(ZoneId.of("Asia/Shanghai")), runId = "later")
        assertTrue(row.matches("11/30 13:56"))
        assertNotEquals(row.key, sessionRow(archive, "Watch", Locale.US).key)
        assertEquals(listOf(later), loadAudioSession(archive, run = runs.last()).clips.map { it.file })
        assertEquals(setOf(early, later), loadAudioSession(archive).clips.map { it.file }.toSet())
    }

    @Test fun missingStaleOrUnreadableTimelineKeepsAnArchiveForUnassignedAudio() {
        val archive = temporary.newFolder()
        val index = WatchRecordingIndex()
        val filenames = setOf("old.ogg", "new.ogg")
        fun listing() = watchRecordingListing(index.runs(archive), filenames)
        assertTrue(listing().needsArchive)
        val journal = File(archive, TimelineJournal.FILE)
        journal.writeText("""{"event":"run_started","run":"old","wall_ms":1000}
            |{"event":"segment_closed","run":"old","file":"old.ogg"}
        """.trimMargin())
        assertTrue(listing().needsArchive)
        assertEquals(listOf(1), listing().entries.map { it.received })
        journal.appendText("\n" + """{"event":"run_started","run":"new","wall_ms":2000}
            |{"event":"segment_closed","run":"new","file":"new.ogg"}
        """.trimMargin())
        assertFalse(listing().needsArchive)
        journal.writeText("incomplete timeline")
        assertTrue(listing().needsArchive)
        assertTrue(listing().entries.isEmpty())
    }
}
