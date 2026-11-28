package dev.koememo.phone

import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class RecordingNamesTest {
    @Test fun renamingOneSourcePreservesAudioAndCanBeCleared() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.filesDir, "audio").apply { mkdirs() }
        val fixture = Files.createTempDirectory(root.toPath(), "names").toFile()
        val first = File(fixture, "watch-a/20261120-094500-1234abcd").apply { mkdirs() }
        val second = File(fixture, "watch-b/${first.name}").apply { mkdirs() }
        val segment = File(first, "run-test-0001.aac").apply { writeText("audio fixture") }
        val names = RecordingNames(context)
        try {
            names.save(first, " 周一项目讨论 ")
            assertEquals("周一项目讨论", RecordingNames(context).get(first.canonicalFile))
            assertNull(names.get(second))
            names.save(first, " ")
            assertNull(RecordingNames(context).get(first))
            assertEquals("audio fixture", segment.readText())
        } finally {
            names.save(first, "")
            fixture.deleteRecursively()
        }
    }
}
