package dev.koememo.phone.playback.infrastructure

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CancellationException

/** One producer and one optional consumer per verified clip. No audio survives the job. */
internal class PcmHandoff(private val maxFrames: Int = 16_000 * 60) {
    private val active = ConcurrentHashMap<String, Feed>()

    private inner class Feed {
        val lock = Object()
        val blocks = ArrayDeque<FloatArray>()
        var frames = 0
        var aborted = false
        var done = false
        var joined = false

        fun offer(pcm: FloatArray) = synchronized(lock) {
            if (aborted) return@synchronized
            if (pcm.size > maxFrames - frames) {
                aborted = true
                blocks.clear()
            } else {
                blocks.addLast(pcm.copyOf()) // ASR may enhance its own samples in place.
                frames += pcm.size
            }
            lock.notifyAll()
        }

        fun next(cancelled: () -> Boolean): FloatArray? = synchronized(lock) {
            while (!aborted && !done && blocks.isEmpty()) {
                if (cancelled()) throw CancellationException()
                lock.wait(100)
            }
            if (aborted) null else blocks.removeFirstOrNull()?.also { frames -= it.size }
        }
    }

    fun read(key: String, cancelled: () -> Boolean, decode: ((FloatArray) -> Unit) -> Unit,
             consume: (FloatArray) -> Unit) {
        val mine = Feed()
        val feed = active.putIfAbsent(key, mine)
        if (feed == null) {
            var success = false
            try {
                decode { mine.offer(it); consume(it) }
                success = true
            } finally {
                active.remove(key, mine)
                synchronized(mine.lock) {
                    mine.done = success
                    if (!success) mine.aborted = true
                    mine.lock.notifyAll()
                }
            }
            return
        }
        val joined = synchronized(feed.lock) {
            if (feed.joined || feed.aborted) false else { feed.joined = true; true }
        }
        if (!joined) return decode(consume)
        var delivered = 0L
        try {
            while (true) {
                if (cancelled()) throw CancellationException()
                val block = feed.next(cancelled) ?: break
                consume(block)
                delivered += block.size
            }
            if (synchronized(feed.lock) { !feed.aborted }) return
        } finally {
            synchronized(feed.lock) { feed.aborted = true; feed.blocks.clear() }
        }
        // Producer cancelled or outpaced us. Rebuild decoder state without duplicating samples.
        decode { block ->
            val skip = minOf(delivered, block.size.toLong()).toInt()
            delivered -= skip
            if (skip < block.size) consume(if (skip == 0) block else block.copyOfRange(skip, block.size))
        }
        check(delivered == 0L)
    }
}
