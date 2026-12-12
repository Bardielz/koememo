package dev.koememo.recovery

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecordingRecoveryTest {
    @get:Rule val temp = TemporaryFolder()
    private val frame = byteArrayOf(-1,-15,96,64,1,31,-4,0)
    private val name = "run-abcdef12-0001.aac"
    private fun journal(run: String) = temp.newFile("events.jsonl").apply {
        writeText("""{"event":"run_started","run":"$run","sample_rate":16000,"elapsed_ms":100,"wall_ms":123}""" + "\n")
    }

    @Test fun pendingPhoneTailSurvivesTornEventAndRepeat() {
        val j = journal("abcdef12")
        j.appendText("""{"event":"seg""")
        val staging = temp.newFolder()
        val f = staging.resolve(name).apply { writeBytes(frame + frame.copyOf(3)) }
        assertEquals(0, RecordingRecovery.reconcile(j, staging) { false })
        assertEquals(1, RecordingRecovery.reconcile(j, staging) { true })
        assertEquals(0, RecordingRecovery.reconcile(j, staging) { true })
        assertArrayEquals(frame, temp.root.resolve(name).readBytes())
        assertEquals(11L, f.length())
        val events = j.readLines().map { JSONObject(it) }
        assertEquals(2, events.size)
        assertEquals(64000L, events.last().getLong("end_pts_us"))
        assertEquals(64, events.last().getString("sha256").length)
    }

    @Test fun crashBetweenRenameAndCommit() {
        val j = journal("abcdef12")
        val pending = temp.newFolder()
        val f = temp.newFile(name).apply { writeBytes(frame) }
        assertEquals(1, RecordingRecovery.reconcile(j, pending) { true })
        assertEquals(0, RecordingRecovery.reconcile(j, pending) { true })
        assertArrayEquals(frame, f.readBytes())
    }

    @Test fun watchKeepsOriginalAndSkipsUnknownRunsAndMissingPredecessors() {
        val j = journal("run-abcdef12")
        val f = temp.newFile(name).apply { writeBytes(frame + frame.copyOf(6)) }
        temp.newFile(name.replace("0001", "0003")).writeBytes(frame)
        temp.newFile(name.replace("abcdef12", "ffffffff")).writeBytes(frame)
        assertEquals(1, RecordingRecovery.reconcile(j) { true })
        assertArrayEquals(frame, f.readBytes())
        assertArrayEquals(frame + frame.copyOf(6), temp.root.resolve("$name.original").readBytes())
        assertEquals(0, RecordingRecovery.reconcile(j) { true })
        assertEquals(2, j.readLines().size)
    }

    @Test fun unrelatedDestinationRemainsIntact() {
        val j = journal("abcdef12")
        val pending = temp.newFolder()
        pending.resolve(name).writeBytes(frame)
        val other = temp.newFile(name).apply { writeBytes(byteArrayOf(7)) }
        assertEquals(0, RecordingRecovery.reconcile(j, pending) { true })
        assertArrayEquals(byteArrayOf(7), other.readBytes())
        assertEquals(1, j.readLines().size)
    }
}
