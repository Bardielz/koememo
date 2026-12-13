package dev.koememo.phone.sync.infrastructure

import dev.koememo.sync.DeltaCatalog
import dev.koememo.sync.Segment
import dev.koememo.sync.segmentCatalog
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** Merge metadata in sequence order first. Only the order of file requests is user-facing. */
internal class IncomingCatalog private constructor(
    private val listing: DeltaCatalog.Listing<Segment>?,
    val items: List<Segment>,
    private val node: File,
    private val checkpoint: File?,
    acknowledged: (Int) -> Boolean
) {
    val changes = listing?.changed?.size ?: items.size
    val incremental = listing?.full == false
    private val bySession = items.groupBy { it.session }
    val sessions get() = bySession.keys

    // Resume partial transfers, then fetch the most recent missing recordings.
    // Keep unchanged files addressable, including a lost file with a valid old receipt.
    private val urgent = items.indices.filter { !incremental || !acknowledged(it) }
    private val first = (if (urgent.isEmpty()) items.indices.toList() else urgent)
        .map { PendingSegment(it, items[it], node, acknowledged(it)) }
        .sortedWith(compareBy<PendingSegment> { it.priority }.thenByDescending { it.index })
    val remainingBytes = first.sumOf { it.remainingBytes }
    val pending = sequence {
        yieldAll(first)
        // Delay the historical audit until new files have started flowing.
        if (incremental && urgent.isNotEmpty()) {
            for (i in items.indices) if (acknowledged(i)) yield(PendingSegment(i, items[i], node, true))
        }
    }

    fun save(observedMs: Long) {
        val changed = listing?.takeUnless { it.full }?.changed?.mapTo(hashSetOf()) { it.session }
        for ((id, segments) in bySession) {
            val dir = File(node, id)
            if (changed == null || id in changed || !File(dir, SyncCatalogFile.FILE).isFile) {
                SyncCatalogFile.save(dir, segments, observedMs)
            }
        }
        // This checkpoint means "metadata merged", never "audio verified".
        if (checkpoint != null && listing != null && (listing.full || changes != 0))
            segmentCatalog.save(checkpoint, listing.index)
    }

    companion object {
        fun read(input: DataInputStream, output: DataOutputStream, node: File,
                 checkpoint: File?, withReceipts: Boolean, progress: () -> Unit): IncomingCatalog {
            if (checkpoint != null) {
                val previous = segmentCatalog.load(checkpoint)
                segmentCatalog.request(output, previous)
                val listing = segmentCatalog.receive(input, previous, progress)
                return IncomingCatalog(listing, listing.index.items, node, checkpoint, listing.receipts::get)
            }
            val count = input.readInt().also { require(it in 0..100_000) }
            val receipts = BooleanArray(count)
            val items = List(count) { index ->
                val item = Segment.read(input)
                receipts[index] = withReceipts && input.readBoolean()
                progress()
                item
            }
            return IncomingCatalog(null, items, node, null, receipts::get)
        }
    }
}
