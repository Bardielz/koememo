package dev.koememo.phone.transcription

import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.sessions.presentation.BrowserRow
import dev.koememo.phone.transcription.infrastructure.offline.*
import dev.koememo.phone.transcription.presentation.batchRows
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TranscriptVersionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val cpu = AsrChoice(AsrFamily.YOUDAO, AsrProcessor.CPU)
    private val gpu = cpu.copy(processor = AsrProcessor.GPU)
    private fun File.save() { parentFile!!.mkdirs(); writeText("saved") }

    @Test fun filteredBatchPreservesTwoRunsInOneDirectory() {
        val dir = tmp.newFolder()
        val first = BrowserRow(dir, "12-01", "", "", runId = "1")
        val second = first.copy(title = "12-02", runId = "2")
        val rows = listOf(first, second, first, second.copy(runId = "3", hasAudio = false),
            first.copy(runId = null, archiveOnly = true))
        assertEquals(listOf(first, second), batchRows(rows))
        assertEquals(listOf(second), batchRows(rows.filter { it.matches("12-02") }))
        assertNotEquals(versionPreference(dir.path, first.runId), versionPreference(dir.path, second.runId))
    }

    @Test fun backendChangesReuseNewCheckpointsAndAnnotations() {
        val paths = TranscriptFiles(tmp.root, "watch/recording", "hash")
        val key = paths.version(cpu)
        assertEquals(cpu.family.modelId, key)
        paths.stream(key).save()
        paths.edits(key).save()
        paths.review(key).save()
        for (processor in AsrProcessor.entries) {
            val version = paths.version(cpu.copy(processor = processor))
            assertEquals(key, version)
            assertEquals("saved", paths.edits(version).readText())
            assertEquals("saved", paths.review(version).readText())
        }
        assertNotEquals(key, paths.version(AsrChoice.legacy))
    }

    @Test fun existingBackendVersionsStaySeparateAndSingleVersionIsReused() {
        val paths = TranscriptFiles(tmp.root, "watch/recording", "hash")
        paths.stream(cpu.key).save()
        paths.edits(cpu.key).save()
        assertEquals(cpu.key, paths.version(gpu))
        paths.stream(gpu.key).save()
        assertEquals(gpu.key, paths.version(gpu))
        assertEquals(cpu.key, paths.version(cpu))
        assertFalse(paths.edits(paths.version(gpu)).exists())
    }

    @Test fun reopeningOldRunFindsItsOwnModelAfterChangingGlobalDefault() {
        val one = SessionClip(File(tmp.root, "audio/watch/one"), "1", null, null, false)
        val two = one.copy(file = File(tmp.root, "audio/watch/two"), hash = "2")
        TranscriptFiles.forClip(tmp.root, one).stream(cpu.key).save()
        TranscriptFiles.forClip(tmp.root, two).legacy(AsrChoice.legacy.key).save()
        assertEquals(cpu, savedChoice(tmp.root, listOf(one), AsrChoice.legacy))
        assertEquals(AsrChoice.legacy, savedChoice(tmp.root, listOf(two), gpu))
        assertEquals(AsrChoice.legacy.key, TranscriptFiles.forClip(tmp.root, two).version(AsrChoice.legacy))
    }

    @Test fun unknownPreferenceFallsBackButPendingWorkCannotRunAsAnotherModel() {
        assertEquals(AsrChoice.legacy, AsrChoice.from("missing-npu"))
        assertNull(AsrChoice.known("missing-npu"))
        assertEquals(AsrChoice.legacy, AsrChoice.from(null))
    }

    @Test fun incompleteModelsCanBeRepairedWithoutPublishingBadStages() {
        val names = setOf("encoder", "decoder")
        val dir = tmp.newFolder("weights")
        File(dir, "encoder").save()
        assertFalse(modelReady(dir, names))
        val stage = tmp.newFolder("stage")
        File(stage, "encoder").save()
        File(stage, "decoder").createNewFile()
        assertThrows(IllegalStateException::class.java) { publishModel(stage, dir, names) }
        assertEquals("saved", File(dir, "encoder").readText())
        File(stage, "decoder").save()
        publishModel(stage, dir, names)
        assertTrue(modelReady(dir, names))
        File(dir, "decoder").writeText("x")
        assertFalse(modelReady(dir, names))
    }
}
