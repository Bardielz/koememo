package dev.koememo.phone

import dev.watchmemory.transfer.LiveAudioSink
import dev.koememo.sync.sha256
import java.io.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiveAudioSinkTest {
    @get:Rule val folder = TemporaryFolder()
    private val name = "run-badc0ffe-0001.ogg"
    private fun message(write: DataOutputStream.() -> Unit): DataInputStream {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { it.write() }
        return DataInputStream(bytes.toByteArray().inputStream())
    }
    private fun chunk(bytes: ByteArray, file: String = name) = message {
        writeUTF(file); writeInt(bytes.size); write(bytes)
    }
    private fun seal(bytes: ByteArray, hash: String = bytes.inputStream().sha256()) = message {
        writeUTF(name); writeLong(bytes.size.toLong()); writeUTF(hash)
    }

    @Test fun streamPublishesExactArchiveFileOnlyAfterSeal() {
        val data = ByteArray(50_000) { it.toByte() }
        var notified = 0
        val file = File(folder.root, name)
        LiveAudioSink(folder.root) { notified++ }.use {
            it.data(chunk(data.copyOfRange(0, 32_768)))
            assertFalse(file.exists())
            it.data(chunk(data.copyOfRange(32_768, data.size)))
            it.seal(seal(data)); it.finished()
        }
        assertArrayEquals(data, file.readBytes())
        assertEquals(1, notified)
    }
    @Test fun interruptionOrBadHashKeepsPreviouslySyncedAudio() {
        val archive = File(folder.root, name).apply { writeText("previous") }
        val data = byteArrayOf(22)
        LiveAudioSink(folder.root) { fail() }.use {
            assertThrows(IllegalArgumentException::class.java) { it.data(chunk(data, "../untrusted.aac")) }
            it.data(chunk(data))
            assertThrows(IllegalArgumentException::class.java) { it.seal(seal(data, "wrong")) }
        }
        assertEquals("previous", archive.readText())
        assertEquals(listOf(name), folder.root.list()!!.toList())
    }
}
