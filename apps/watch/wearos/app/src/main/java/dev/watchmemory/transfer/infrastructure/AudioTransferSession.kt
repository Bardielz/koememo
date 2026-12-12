package dev.watchmemory.transfer.infrastructure

import android.content.Context
import io.github.bardielz.fieldsignal.peer.*
import dev.watchmemory.transfer.P2P_CHANNEL
import dev.watchmemory.transfer.ArchiveChannel
import dev.watchmemory.transfer.P2P_ROUTED_CHANNEL
import dev.koememo.sync.*
import dev.koememo.telemetry.SyncMetrics
import dev.koememo.telemetry.TelemetrySource
import dev.watchmemory.transfer.P2P_DELTA_CHANNEL
import java.io.*

class AudioTransferSession(private val context: Context, private val diagnosticsEnabled: Boolean,
    private val telemetry: TelemetrySource) {
    private class Snapshot(val segments: List<Segment>, val sources: Map<String, SegmentJournal.Snapshot>)

    // Serialize only the local index transaction, never network or media I/O.
    private fun catalog(incremental: Boolean): Pair<Snapshot, DeltaCatalog.Index<Segment>?> {
        val graph = dev.watchmemory.bootstrap.AppGraph.get(context)
        graph.repository.recoverTails { !graph.state.busy }
        val journals = graph.repository.journals
        return synchronized(journals) {
            val root = File(context.filesDir, "recordings")
            val files = root.listFiles().orEmpty().sortedBy { it.name }.map { File(it, "events.jsonl") }.filter { it.isFile }
            journals.retain(files.toSet())
            val sources = mutableMapOf<String, SegmentJournal.Snapshot>()
            val current = buildList {
                for (file in files) {
                    val dir = requireNotNull(file.parentFile)
                    val snapshot = journals.snapshot(file)
                    sources[dir.name] = snapshot
                    for (entry in snapshot.segments) {
                        val source = File(dir, entry.name)
                        // One stat per closed object. Verify the type before opening a requested file.
                        if (source.length() == entry.size) add(entry)
                    }
                }
            }
            val index = if (incremental) {
                val cache = File(context.cacheDir, "outgoing-v3.index")
                val previous = segmentCatalog.load(cache)
                segmentCatalog.update(previous, current).also {
                    if (it !== previous) segmentCatalog.save(cache, it)
                }
            } else null
            Snapshot(index?.items ?: current, sources) to index
        }
    }

    private fun sendTimelines(output: DataOutputStream, snapshot: Snapshot, includeContext: Boolean,
                              progress: TransferProgress, deltaInput: DataInputStream?) {
        val sessions = snapshot.segments.groupBy { it.session }
        // Drain all digests before writing a potentially large response on a bounded channel.
        val digests = deltaInput?.let { input ->
            sessions.keys.sorted().associateWith { input.readUTF().also { require(it.isEmpty() || it.length == 64) } }
        }
        output.writeInt(sessions.size)
        for ((id, segments) in sessions) {
            val catalog = segments.associate { it.name to it.hash }
            output.writeUTF(id)
            val journal = File(context.filesDir, "recordings/$id/events.jsonl")
            val source = snapshot.sources.getValue(id)
            if (digests != null) source.sendContext(output, journal, catalog, digests.getValue(id)) { progress.advanced(0) }
            else writeTimelineSnapshot(output, journal, catalog, includeContext, source.limit) { progress.advanced(0) }
        }
        output.flush()
    }

    fun serve(peer: PeerChannel) {
        val channel = peer as? ArchiveChannel ?: ArchiveChannel(peer)
        val timer = java.util.Timer(true)
        val progress = TransferProgress(android.os.SystemClock::elapsedRealtime)
        val incremental = channel.path.startsWith("$P2P_DELTA_CHANNEL/")
        val routeHints = incremental || channel.path.startsWith("$P2P_ROUTED_CHANNEL/")
        val upgrade = routeHints || channel.path.startsWith("$P2P_CHANNEL/")
        val withContext = upgrade || channel.path.startsWith("$CONTEXT_CHANNEL/")
        val withTimeline = withContext || channel.path.startsWith("$TIMELINE_CHANNEL/")
        val withReceipts = withTimeline || channel.path.startsWith("$RECEIPTS_CHANNEL/")
        val prefix = when { incremental -> P2P_DELTA_CHANNEL; routeHints -> P2P_ROUTED_CHANNEL; upgrade -> P2P_CHANNEL; withContext -> CONTEXT_CHANNEL; withTimeline -> TIMELINE_CHANNEL; withReceipts -> RECEIPTS_CHANNEL; else -> CHANNEL }
        val session = channel.path.removePrefix("$prefix/").takeIf {
            it.matches(Regex("[0-9a-f-]{36}"))
        }
        val metrics = if (diagnosticsEnabled)
            SyncMetrics(context, "watch", session ?: "legacy", telemetry) else null
        metrics?.transport = "wear_data_layer"
        var outcome = "interrupted"
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        fun details() = "session=${session ?: "legacy"} side=watch stage=${progress.stage} segment=${progress.segment} bytes=${progress.bytes}"
        timer.schedule(object : java.util.TimerTask() {
            override fun run() {
                if (progress.expired(180_000L)) {
                    android.util.Log.w("KoeMemoSync", "${details()} reason=idle_timeout")
                    timedOut.set(true)
                    cancel()
                    channel.close()
                }
            }
        }, 5_000L, 5_000L)
        try {
            require(channel.path == CHANNEL || session != null && channel.path == "$prefix/$session")
            var output = DataOutputStream(channel.output().buffered())
            var input = DataInputStream(channel.input().buffered())
            metrics?.enter("catalog")
            progress.enter("catalog")
            val (snapshot, index) = catalog(incremental)
            val entries = snapshot.segments
            val receipts = context.getSharedPreferences("sync_receipts", Context.MODE_PRIVATE)
            fun received(entry: Segment) = receipts.getBoolean(channel.nodeId + "/" + entry.hash, false)
            if (index != null) {
                segmentCatalog.respond(input, output, index, ::received)
            } else {
                output.writeInt(entries.size)
                entries.forEach { entry ->
                    entry.send(output)
                    if (withReceipts) output.writeBoolean(received(entry))
                }
                output.flush()
            }
            if (upgrade) {
                val recording = context.getSharedPreferences("recording", Context.MODE_PRIVATE).getBoolean("recording", false)
                WifiPeer.join(context, input, output, permitted = !recording, routeHints = routeHints)?.let { peer ->
                    channel.attach(peer)
                    input = DataInputStream(peer.input().buffered())
                    output = DataOutputStream(peer.output().buffered())
                    metrics?.transport = "wifi_tls"
                }
            }
            while (true) {
                metrics?.enter("request")
                progress.enter("request")
                val index = input.readInt()
                if (index == -1) {
                    if (withTimeline) {
                        progress.enter("timeline")
                        sendTimelines(output, snapshot, withContext, progress, if (incremental) input else null)
                        require(input.readBoolean()) { "时间轴未确认" }
                    }
                    output.writeBoolean(true)
                    if (incremental) {
                        val idle = !context.getSharedPreferences("recording", Context.MODE_PRIVATE).getBoolean("recording", false)
                        output.writeBoolean(idle && snapshot.sources.any { (id, source) ->
                            File(context.filesDir, "recordings/$id/events.jsonl").length() > source.limit
                        })
                    }
                    output.flush()
                    break
                }
                val entry = entries[index]
                val file = File(File(context.filesDir, "recordings/" + entry.session), entry.name)
                require(file.isFile && file.length() == entry.size)
                val offset = input.readLong()
                require(offset in 0..entry.size)
                metrics?.enter("send")
                progress.enter("send", entry.name, offset)
                file.inputStream().use { source ->
                    source.channel.position(offset)
                    copyExactly(source, output, entry.size-offset) { count ->
                        progress.advanced(count)
                        metrics?.copied(count)
                    }
                }
                output.flush()
                metrics?.enter("ack")
                progress.enter("ack")
                require(input.readUTF() == entry.hash)
                check(receipts.edit()
                    .putBoolean(channel.nodeId + "/" + entry.hash, true).commit())
                metrics?.confirmed(offset, entry.size)
            }
            outcome = "completed"
            android.util.Log.i("KoeMemoSync", "${details()} reason=completed")
        } catch (e: Exception) {
            outcome = e.javaClass.simpleName
            android.util.Log.w("KoeMemoSync","${details()} reason=${e.javaClass.simpleName}", e)
        } finally {
            timer.cancel()
            try { channel.close() } finally {
                metrics?.finish(if (timedOut.get()) "idle_timeout" else outcome)
            }
        }
    }
}
