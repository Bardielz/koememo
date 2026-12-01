package dev.koememo.phone.recording.infrastructure

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.MutableLiveData
import dev.koememo.phone.LibraryActivity
import dev.koememo.phone.R
import dev.koememo.phone.sync.infrastructure.RecordingSyncService
import dev.watchmemory.transfer.LiveAudio
import dev.watchmemory.transfer.LiveAudioSink
import io.github.bardielz.fieldsignal.peer.PeerChannel
import io.github.bardielz.fieldsignal.peer.WearPeers
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID

internal data class WatchStreamState(val active: Boolean = false, val since: Long = 0, val label: Int = 0)

class WatchStreamService : Service() {
    companion object {
        const val STOP = "stop_watch_stream"
        internal val state = MutableLiveData(WatchStreamState())
        private const val CHANNEL = "watch_live_audio"
        private const val NOTICE = 411
    }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stopping = false
    @Volatile private var disposed = false
    @Volatile private var channel: PeerChannel? = null
    private var worker: Thread? = null
    private val abort = Runnable { channel?.close() }
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            if (worker == null) stopSelf() else if (!stopping) {
                stopping = true
                publish(WatchStreamState(true, label = R.string.record_saving))
                main.postDelayed(abort, 15_000)
            }
            return START_NOT_STICKY
        }
        val node = intent?.getStringExtra("node")
        if (worker != null) return START_NOT_STICKY
        if (node.isNullOrBlank()) { stopSelf(); return START_NOT_STICKY }
        val notices = getSystemService(NotificationManager::class.java)
        notices.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.watch_input), NotificationManager.IMPORTANCE_LOW))
        startForeground(NOTICE, notification(R.string.watch_wait), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        state.value = WatchStreamState(true, label = R.string.watch_wait)
        worker = Thread({
            val result = try {
                receive(node)
            } catch (error: Exception) {
                android.util.Log.w("KoeMemoLive", "Phone audio stream ended", error)
                R.string.watch_stream_interrupted
            }
            main.post {
                if (!disposed) {
                    state.value = WatchStreamState(label = result)
                    RecordingSyncService.libraryChanged.value = Unit
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }, "KoeMemoPhoneStream").also { it.start() }
        return START_NOT_STICKY
    }

    private fun receive(node: String): Int {
        val peers = WearPeers(this) { check(!disposed && !stopping) }
        val link = try { peers.open(node, LiveAudio.PATH + UUID.randomUUID()) }
            catch (error: Exception) { if (stopping) return R.string.watch_stream_cancelled else throw error }
        channel = link
        var sink: LiveAudioSink? = null
        var sentStop = false
        var started = false
        var saved = false
        var last = WatchStreamState(true, label = R.string.watch_wait)
        val watchdog = java.util.Timer(true)
        val lastReply = java.util.concurrent.atomic.AtomicLong(SystemClock.elapsedRealtime())
        watchdog.schedule(object : java.util.TimerTask() {
            override fun run() { if (SystemClock.elapsedRealtime() - lastReply.get() > 25_000) link.close() }
        }, 5_000, 5_000)
        try {
            val input = DataInputStream(link.input().buffered())
            val output = DataOutputStream(link.output())
            while (!disposed) {
                val sendStop = stopping && !sentStop
                output.writeByte(if (sendStop) LiveAudio.STOP else LiveAudio.NEXT); output.flush()
                sentStop = sentStop || sendStop
                val reply = input.readUnsignedByte()
                when (reply) {
                    LiveAudio.WAIT -> Unit
                    LiveAudio.ACTIVE -> {
                        check(sink == null)
                        val id = input.readUTF()
                        require(id.matches(LiveAudio.sessionName))
                        val watch = node.toByteArray().joinToString("") { "%02x".format(it) }
                        sink = LiveAudioSink(File(filesDir, "audio/$watch/$id")) {
                            saved = true
                            RecordingSyncService.libraryChanged.postValue(Unit)
                        }
                    }
                    LiveAudio.DATA -> checkNotNull(sink).data(input)
                    LiveAudio.SEAL -> checkNotNull(sink).seal(input)
                    LiveAudio.FAILED -> {
                        output.writeByte(LiveAudio.ACK); output.flush()
                        return R.string.watch_stream_interrupted
                    }
                    LiveAudio.END -> {
                        if (!sentStop) sink?.finished()
                        output.writeByte(LiveAudio.ACK); output.flush()
                        return when { saved -> R.string.watch_stream_saved; started -> R.string.watch_stream_detached
                            else -> R.string.watch_stream_cancelled }
                    }
                    else -> error("Unknown live audio message")
                }
                val elapsed = input.readLong()
                lastReply.set(SystemClock.elapsedRealtime())
                if (elapsed >= 0) started = true
                val since = if (elapsed >= 0 && last.since == 0L) (SystemClock.elapsedRealtime() - elapsed).coerceAtLeast(1) else last.since
                val next = WatchStreamState(true, since, if (sink == null) R.string.watch_wait else
                    if (started) R.string.watch_streaming else R.string.record_preparing)
                if (next != last) {
                    last = next
                    main.post { if (!stopping && !disposed) publish(next) }
                }
                if (reply == LiveAudio.WAIT && !stopping) SystemClock.sleep(800)
                if (reply == LiveAudio.WAIT && sentStop) SystemClock.sleep(200)
            }
            return R.string.watch_stream_interrupted
        } finally {
            watchdog.cancel()
            try { sink?.close() } finally { link.close(); channel = null }
        }
    }

    private fun publish(value: WatchStreamState) {
        state.value = value
        getSystemService(NotificationManager::class.java).notify(NOTICE, notification(value.label))
    }
    private fun notification(label: Int): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stop = PendingIntent.getService(this, NOTICE, Intent(this, WatchStreamService::class.java).setAction(STOP), flags)
        val open = PendingIntent.getActivity(this, NOTICE, Intent(this, LibraryActivity::class.java), flags)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_watch).setContentTitle(getString(R.string.watch_input))
            .setContentText(getString(label)).setOnlyAlertOnce(true).setOngoing(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop_save), stop).build()).build()
    }
    override fun onDestroy() {
        disposed = true
        main.removeCallbacks(abort)
        channel?.close()
        if (state.value?.active == true) state.value = WatchStreamState(label = R.string.watch_stream_interrupted)
        super.onDestroy()
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        channel?.close()
        stopSelf()
    }
}
