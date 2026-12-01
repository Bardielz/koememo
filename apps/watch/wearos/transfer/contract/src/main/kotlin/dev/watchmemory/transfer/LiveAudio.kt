package dev.watchmemory.transfer

import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/** Each phone poll gets exactly one reply. Only sealed, verified files enter the library. */
object LiveAudio {
    const val CAPABILITY = "koememo_live_audio_v1"
    const val PATH = "/koememo/live/v1/"
    const val NEXT = 1
    const val STOP = 2
    const val ACK = 3
    const val WAIT = 1
    const val ACTIVE = 2
    const val DATA = 3
    const val SEAL = 4
    const val END = 5
    const val FAILED = 6
    const val MAX_CHUNK = 32 * 1024
    const val MAX_FILE = 64L * 1024 * 1024
    val sessionName = Regex("[A-Za-z0-9-]{1,100}")
    val fileName = Regex("run-[a-f0-9]{8}-[0-9]{4,}\\.(aac|ogg)")
}

/** Distinct staging files allow archive sync and the live stream to converge on the same file. */
class LiveAudioSink(private val directory: File, private val published: () -> Unit) : AutoCloseable {
    private var name: String? = null
    private var partial: File? = null
    private var output: FileOutputStream? = null
    private var count = 0L
    private val digest = MessageDigest.getInstance("SHA-256")

    fun data(input: DataInputStream) {
        val next = input.readUTF()
        require(next.matches(LiveAudio.fileName) && (name == null || name == next))
        val size = input.readInt()
        require(size in 1..LiveAudio.MAX_CHUNK && count + size <= LiveAudio.MAX_FILE)
        val bytes = ByteArray(size)
        input.readFully(bytes)
        if (name == null) {
            check(directory.isDirectory || directory.mkdirs())
            partial = File(directory, ".$next.live.part")
            output = FileOutputStream(partial!!)
            name = next
        }
        output!!.write(bytes)
        digest.update(bytes)
        count += size
    }

    fun seal(input: DataInputStream) {
        val next = input.readUTF()
        require(next == name && input.readLong() == count)
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        require(input.readUTF() == hash)
        output!!.fd.sync()
        output!!.close()
        output = null
        check(partial!!.renameTo(File(directory, next)))
        partial = null
        name = null
        count = 0
        published()
    }

    fun finished() = check(name == null)
    override fun close() {
        try { output?.close() } finally { partial?.delete() }
    }
}
