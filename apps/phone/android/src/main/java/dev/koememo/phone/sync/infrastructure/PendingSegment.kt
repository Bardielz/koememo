package dev.koememo.phone.sync.infrastructure

import dev.koememo.sync.Segment
import dev.koememo.sync.Sha256Reader
import java.io.File

internal class PendingSegment(val index: Int, val item: Segment, nodeDirectory: File, val acknowledged: Boolean) {
    private val directory = File(nodeDirectory, item.session)
    val target = File(directory, item.name)
    val part by lazy(LazyThreadSafetyMode.NONE) { File(directory, "${item.name}.${item.hash}.part") }

    // Snapshot once. Sorting must not stat files inside each comparator invocation.
    val priority by lazy(LazyThreadSafetyMode.NONE) {
        when {
            part.length() in 1..item.size -> 0
            target.length() != item.size -> 1
            else -> 2
        }
    }

    // Routing hint only. A same-size target still undergoes SHA-256 verification.
    val remainingBytes: Long get() = if (target.isFile && target.length() == item.size) 0L
        else item.size - (part.length().takeIf { it in 0..item.size } ?: 0L)

    fun verified(reader: Sha256Reader = Sha256Reader()) =
        target.isFile && target.length() == item.size && target.inputStream().use(reader::read) == item.hash
}
