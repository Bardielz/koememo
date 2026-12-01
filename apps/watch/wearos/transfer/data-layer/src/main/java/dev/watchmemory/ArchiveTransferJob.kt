package dev.watchmemory

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.watchmemory.transfer.ArchiveChannel
import dev.watchmemory.transfer.IncomingTransferHandler
import dev.watchmemory.transfer.datalayer.R
import io.github.bardielz.fieldsignal.peer.PeerChannel
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A Wear callback delivers the socket. JobScheduler owns its execution lifetime. */
class ArchiveTransferJob : JobService() {
    companion object {
        private const val TAG = "KoeMemoSync"
        private const val NOTIFICATIONS = "archive_transfer"
        private const val NOTICE = 20431
        private val main = Handler(Looper.getMainLooper())
        private val waiting = ConcurrentHashMap<Int, ArchiveChannel>()

        fun enqueue(context: Context, peer: PeerChannel) {
            val channel = ArchiveChannel(peer)
            val jobs = context.getSystemService(JobScheduler::class.java)
            val id = UUID.randomUUID().hashCode() and Int.MAX_VALUE
            if (waiting.putIfAbsent(id, channel) != null) { channel.close(); return }
            val component = ComponentName(context, ArchiveTransferJob::class.java)
            fun schedule(expedited: Boolean): Boolean {
                val builder = JobInfo.Builder(id, component)
                if (expedited && Build.VERSION.SDK_INT >= 31) builder.setExpedited(true)
                else builder.setOverrideDeadline(0)
                return jobs.schedule(builder.build()) == JobScheduler.RESULT_SUCCESS
            }
            try {
                val scheduled = (Build.VERSION.SDK_INT >= 31 && schedule(true)) || schedule(false)
                check(scheduled) { "JobScheduler rejected archive transfer" }
                // A delayed job cannot reuse the phone's socket after its 120 s timeout.
                main.postDelayed({
                    if (waiting.remove(id, channel)) {
                        jobs.cancel(id)
                        channel.close()
                    }
                }, 90_000)
            } catch (error: RuntimeException) {
                waiting.remove(id, channel)
                channel.close()
                Log.w(TAG, "side=watch reason=schedule_failed", error)
            }
        }
    }

    private val active = mutableMapOf<Int, ArchiveChannel>()
    private fun promote(): Boolean {
        val notice = Notification.Builder(this, NOTIFICATIONS).setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.archive_transfer)).setLocalOnly(true).setOngoing(true)
            .setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_PROGRESS).build()
        return try {
            startForeground(NOTICE, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            Log.i(TAG, "side=watch archive_foreground=active")
            true
        } catch (error: IllegalStateException) {
            Log.w(TAG, "side=watch archive_foreground=requires_user_action", error)
            false
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (active.isNotEmpty()) promote() else stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun releaseIfIdle() {
        if (active.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }
    override fun onStartJob(params: JobParameters): Boolean {
        val id = params.jobId
        val channel = waiting.remove(id) ?: return false // Previous process owned the socket.
        active[id] = channel
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(NOTIFICATIONS, getString(R.string.archive_transfer),
            NotificationManager.IMPORTANCE_LOW))
        val protect = PendingIntent.getForegroundService(this, id, Intent(this, ArchiveTransferJob::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        if (!promote()) {
            val notice = Notification.Builder(this, NOTIFICATIONS).setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.archive_transfer)).setLocalOnly(true).setOngoing(true)
            .setContentText(getString(R.string.archive_background)).setContentIntent(protect)
            .setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_PROGRESS).build()
            if (Build.VERSION.SDK_INT >= 34) setNotification(params, id, notice, JOB_END_NOTIFICATION_POLICY_REMOVE)
            else notifications.notify(id, notice)
        }
        Log.i(TAG, "side=watch archive_job=start id=$id")
        Thread({
            try { (application as IncomingTransferHandler).serve(channel) }
            finally {
                try { channel.close() } finally {
                    main.post {
                        if (active.remove(id) != null) {
                            if (Build.VERSION.SDK_INT < 34) notifications.cancel(id)
                            jobFinished(params, false)
                            releaseIfIdle()
                            Log.i(TAG, "side=watch archive_job=end id=$id")
                        }
                    }
                }
            }
        }, "KoeMemoArchiveSender").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val id = params.jobId
        val reason = if (Build.VERSION.SDK_INT >= 31) params.stopReason else -1
        Log.i(TAG, "side=watch archive_job=stopped id=$id reason=$reason")
        active.remove(id)?.close()
        releaseIfIdle()
        if (Build.VERSION.SDK_INT < 34) getSystemService(NotificationManager::class.java).cancel(id)
        return false // The phone resumes the partial file over a fresh connection.
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        active.values.toList().forEach { it.close() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
}
