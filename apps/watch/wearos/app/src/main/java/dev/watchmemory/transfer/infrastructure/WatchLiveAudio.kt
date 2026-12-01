package dev.watchmemory.transfer.infrastructure

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import dev.watchmemory.R
import dev.watchmemory.bootstrap.AppGraph
import dev.watchmemory.transfer.LiveAudio
import io.github.bardielz.fieldsignal.peer.PeerChannel
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Only a tap in the watch foreground may attach a peer or start a recording. */
object WatchLiveAudio {
    const val REQUEST = "liveRequest"
    private const val NOTICE = 410
    private class Request(val id: String) {
        @Volatile var accepted = false
        @Volatile var owned = false
        @Volatile var run: LiveWatchRun? = null
        @Volatile var cancelled = false
        val created = SystemClock.elapsedRealtime()
    }
    private val peer = AtomicReference<Request?>()
    @Volatile var current: LiveWatchRun? = null
        private set
    private val main = Handler(Looper.getMainLooper())

    fun pending(): String? = peer.get()?.takeIf { !it.accepted && !it.cancelled && !expired(it) }?.id
    private fun expired(request: Request) = SystemClock.elapsedRealtime() - request.created > 60_000
    @Synchronized fun accept(context: Context, id: String) {
        val request = peer.get()?.takeIf { it.id == id && pending() == id } ?: return
        request.accepted = true
        val run = current
        if (run != null && !run.ended) request.run = run else {
            request.owned = true
            context.startForegroundService(Intent(context, dev.watchmemory.RecordingService::class.java)
                .setAction("START").putExtra(REQUEST, id))
        }
    }

    fun mayStart(id: String) = peer.get()?.let { it.id == id && it.accepted && !it.cancelled && !expired(it) } == true
    fun began(run: LiveWatchRun, id: String?) {
        current = run
        peer.get()?.takeIf { it.id == id && it.accepted }?.run = run
    }
    fun ended(failed: Boolean) {
        current?.apply { this.failed = failed; ended = true }
        current = null
    }

    fun serve(context: Context, channel: PeerChannel) {
        val id = channel.path.removePrefix(LiveAudio.PATH)
        val request = Request(id)
        if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id || !peer.compareAndSet(null, request)) {
            channel.close()
            return
        }
        Thread({
            val notices = context.getSystemService(NotificationManager::class.java)
            val timer = java.util.Timer(true)
            val lastPoll = java.util.concurrent.atomic.AtomicLong(SystemClock.elapsedRealtime())
            timer.schedule(object : java.util.TimerTask() {
                override fun run() {
                    if (SystemClock.elapsedRealtime() - lastPoll.get() > 25_000) channel.close()
                }
            }, 5_000, 5_000)
            try {
                val open = PendingIntent.getActivity(context, NOTICE,
                    Intent(context, dev.watchmemory.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE)
                notices.createNotificationChannel(NotificationChannel("live_request", "手机录音请求", NotificationManager.IMPORTANCE_HIGH))
                notices.notify(NOTICE, NotificationCompat.Builder(context, "live_request").setSmallIcon(R.drawable.ic_mic)
                    .setContentTitle("手机请求手表录音").setContentText("打开手表录音页确认并传输").setContentIntent(open)
                    .setAutoCancel(true).setTimeoutAfter(60_000).build())
                val input = DataInputStream(channel.input())
                val output = DataOutputStream(channel.output().buffered())
                val cursor = LiveWatchCursor()
                var announced = false
                while (true) {
                    val command = input.readUnsignedByte()
                    lastPoll.set(SystemClock.elapsedRealtime())
                    require(command == LiveAudio.NEXT || command == LiveAudio.STOP)
                    val run = request.run
                    if (command == LiveAudio.STOP) {
                        synchronized(this) { request.cancelled = true }
                        if (request.owned) main.post {
                            if (current?.owner == id) AppGraph.get(context).controls
                                .send(dev.watchmemory.recording.application.RecordingCommand.PAUSE)
                        }
                        if (run == null || !request.owned) {
                            output.writeByte(LiveAudio.END); output.flush(); break
                        }
                    }
                    if (run == null) {
                        if (expired(request)) { output.writeByte(LiveAudio.FAILED); output.flush(); break }
                        output.writeByte(LiveAudio.WAIT)
                    } else if (!announced) {
                        notices.cancel(NOTICE)
                        output.writeByte(LiveAudio.ACTIVE); output.writeUTF(run.plan.sessionId.value)
                        announced = true
                    } else if (!cursor.next(run, output)) {
                        output.flush()
                        break
                    }
                    // Elapsed durations cross devices safely without comparing their clocks.
                    val first = run?.firstFrame ?: 0L
                    output.writeLong(if (first == 0L) -1L else SystemClock.elapsedRealtime() - first)
                    output.flush()
                }
                check(input.readUnsignedByte() == LiveAudio.ACK)
            } catch (error: Exception) {
                android.util.Log.i("KoeMemoLive", "Watch audio channel closed", error)
            } finally {
                timer.cancel()
                notices.cancel(NOTICE)
                peer.compareAndSet(request, null)
                channel.close()
            }
        }, "KoeMemoWatchStream").start()
    }
}
