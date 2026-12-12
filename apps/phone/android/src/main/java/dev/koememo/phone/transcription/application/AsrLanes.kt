package dev.koememo.phone.transcription.application

import io.github.bardielz.fieldsignalkit.runtime.InferenceBudget
import io.github.bardielz.fieldsignalkit.runtime.Workload
import java.util.concurrent.CancellationException

/** All model owners share one budget. A lease ends only after the owner releases native state. */
internal object InferenceCoordinator {
    private val monitor = Object()
    private val budget = InferenceBudget(2)
    private var waitingLive = 0
    val liveWaiting get() = synchronized(monitor) { waitingLive > 0 }
    val offlineCapacity get() = synchronized(monitor) { budget.backgroundSlots }
    @Volatile var changed: (() -> Unit)? = null

    fun tryAcquire(kind: Workload): Boolean {
        val granted = synchronized(monitor) { budget.acquire(kind) }
        if (granted && kind != Workload.TRANSCRIBE && kind != Workload.LIVE) changed?.invoke()
        return granted
    }

    fun release(kind: Workload) {
        synchronized(monitor) {
            budget.release(kind)
            monitor.notifyAll()
        }
        if (kind != Workload.TRANSCRIBE && kind != Workload.LIVE) changed?.invoke()
    }

    fun <T> run(kind: Workload, cancelled: () -> Boolean = { false }, block: () -> T): T {
        var waiting = kind == Workload.LIVE
        if (waiting) synchronized(monitor) { budget.requestLive(); waitingLive++ }
        try {
            if (kind == Workload.LIVE) changed?.invoke()
            synchronized(monitor) {
                while (true) {
                    if (cancelled()) throw CancellationException()
                    if (budget.acquire(kind)) break
                    monitor.wait(250)
                }
                if (waiting) {
                    waitingLive--
                    waiting = false
                }
            }
            try {
                if (kind != Workload.TRANSCRIBE && kind != Workload.LIVE) changed?.invoke()
                return block()
            } finally { release(kind) }
        } finally {
            if (kind == Workload.LIVE) {
                synchronized(monitor) {
                    if (waiting) waitingLive--
                    budget.endLiveRequest()
                    monitor.notifyAll()
                }
                changed?.invoke()
            }
        }
    }
}

internal object AsrLanes {
    val offlineCapacity get() = InferenceCoordinator.offlineCapacity
    var changed: (() -> Unit)?
        get() = InferenceCoordinator.changed
        set(value) { InferenceCoordinator.changed = value }
    fun <T> offline(block: () -> T) = InferenceCoordinator.run(Workload.TRANSCRIBE, block = block)
    fun <T> live(block: () -> T) = InferenceCoordinator.run(Workload.LIVE, block = block)
}
