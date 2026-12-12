package dev.koememo.phone

import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sync.infrastructure.IncomingCatalog
import dev.koememo.phone.sync.infrastructure.SyncCatalogFile
import dev.koememo.phone.transcription.infrastructure.offline.TaskLedger
import dev.koememo.sync.DeltaCatalog
import dev.koememo.sync.Segment
import dev.koememo.sync.segmentCatalog
import dev.koememo.sync.sha256
import io.github.bardielz.fieldsignalkit.runtime.TaskState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.nio.file.Files

class DeltaSyncTest {
    private fun fixture(test: (File) -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "delta-test").toFile()
        try { test(root) } finally { root.deleteRecursively() }
    }

    @Test fun onlyMergedMetadataAdvancesAndOldAudioCanStillBeRepaired() = fixture { root ->
        val checkpoint = File(root, "cursor")
        val dir = File(root, "recording")
        fun item(name: String) = Segment(dir.name, name, 100, ByteArray(100).inputStream().sha256())
        val a = item("one.aac")
        val b = item("two.aac")
        val first = segmentCatalog.update(segmentCatalog.empty(), listOf(a))
        val next = segmentCatalog.update(first, listOf(a, b))
        fun receive(index: DeltaCatalog.Index<Segment>, acknowledged: (Segment) -> Boolean): IncomingCatalog {
            val request = ByteArrayOutputStream()
            segmentCatalog.request(DataOutputStream(request), segmentCatalog.load(checkpoint))
            val reply = ByteArrayOutputStream()
            segmentCatalog.respond(DataInputStream(request.toByteArray().inputStream()), DataOutputStream(reply), index, acknowledged)
            val actual = ByteArrayOutputStream()
            val catalog = IncomingCatalog.read(DataInputStream(reply.toByteArray().inputStream()),
                DataOutputStream(actual), root, checkpoint, true) {}
            assertArrayEquals(request.toByteArray(), actual.toByteArray())
            return catalog
        }
        receive(first) { false }.save(1)
        File(dir, a.name).writeBytes(ByteArray(100) { 1 })
        val update = receive(next) { it == a }
        assertEquals(1, update.changes)
        assertEquals(first.sequence, segmentCatalog.load(checkpoint).sequence)
        assertEquals(listOf(b, a), update.pending.map { it.item }.toList())
        update.save(2)
        assertEquals(setOf(a.name, b.name), SyncCatalogFile.read(dir)!!.hashes.keys)
        val retry = receive(next) { it == a }
        assertEquals(0, retry.changes)
        assertEquals(100L, retry.remainingBytes)
        assertFalse(retry.pending.last().verified())
        receive(segmentCatalog.update(next, listOf(b))) { true }.save(3)
        assertEquals(setOf(b.name), SyncCatalogFile.read(dir)!!.hashes.keys)
        assertTrue(File(dir, a.name).isFile)
    }

    @Test fun oldPeersReceiveNoCursorBytes() = fixture { root ->
        val item = Segment("legacy", "test.ogg", 123, "b".repeat(64))
        val legacy = ByteArrayOutputStream()
        DataOutputStream(legacy).use { it.writeInt(1); item.send(it); it.writeBoolean(true) }
        val outbound = ByteArrayOutputStream()
        val catalog = IncomingCatalog.read(DataInputStream(legacy.toByteArray().inputStream()),
            DataOutputStream(outbound), root, null, true) {}
        assertTrue(catalog.pending.single().acknowledged)
        assertEquals(0, outbound.size())
        assertFalse(catalog.incremental)
    }

    @Test fun completionOnlyAppliesToAudioConfirmedByTheSameTask() = fixture { root ->
        val ledger = TaskLedger(root, "archive#today", "model", "original")
        ledger.expected.add("one.aac")
        ledger.confirm("one.aac", "a".repeat(64), JSONObject().put("complete", true).put("windows", JSONArray()))
        ledger.sealed = true
        ledger.save(TaskState.COMPLETE, null)
        assertFalse(ledger.hasLateAudio(setOf("one.aac")))
        assertTrue(ledger.hasLateAudio(setOf("one.aac", "two.aac")))
        assertFalse(TaskLedger(root, "archive#today", "model", "other").hasLateAudio(setOf("two.aac")))
    }
}
