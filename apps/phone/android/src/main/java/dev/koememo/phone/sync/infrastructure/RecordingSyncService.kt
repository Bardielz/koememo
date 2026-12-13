package dev.koememo.phone.sync.infrastructure

import android.app.*
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import io.github.bardielz.fieldsignal.peer.*
import dev.watchmemory.transfer.P2P_CHANNEL
import dev.watchmemory.transfer.P2P_DELTA_CAPABILITY
import dev.watchmemory.transfer.P2P_DELTA_CHANNEL
import dev.watchmemory.transfer.P2P_CAPABILITY
import dev.watchmemory.transfer.P2P_ROUTED_CAPABILITY
import dev.watchmemory.transfer.P2P_ROUTED_CHANNEL
import dev.koememo.phone.LibraryActivity
import dev.koememo.phone.R
import dev.koememo.phone.SyncService
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.sync.*
import dev.koememo.telemetry.SyncMetrics
import java.io.*
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private class WatchUnavailable : IOException("手表暂不可达")

internal enum class SyncPhase { DISCOVER, TRANSFER, WAITING, PAUSED, FAILED, COMPLETE }

abstract class RecordingSyncService : JobService() {
    companion object {
        const val RESUME = "dev.koememo.phone.RESUME_PENDING"
        internal const val PHASE = "sync_phase"
        const val PENDING = "pending_session"
        internal val libraryChanged = androidx.lifecycle.MutableLiveData<Unit>()
        const val PAUSE = "dev.koememo.phone.PAUSE_SYNC"
        internal const val RECOVERY_JOB = 0x4b53594e
        private const val DELAY = 60_000L
        private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        private val closer = java.util.concurrent.Executors.newCachedThreadPool()
        @Volatile private var owner: RecordingSyncService? = null
        val running get() = owner != null
        internal val stopping get() = owner?.stopped?.count == 0L
    }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var stopped = CountDownLatch(1)
    @Volatile private var connections: TransferConnections? = null
    private val prefs by lazy { getSharedPreferences("sync_state", MODE_PRIVATE) }
    private lateinit var session: String
    private var stage = "discover"
    private var catalogSize = 0
    private var completedEntries = 0
    private var segment = "-"
    private var bytes = 0L
    private val jobs by lazy { getSystemService(JobScheduler::class.java) }
    private var job: JobParameters? = null
    private var foreground = false
    private var destroyed = false

    private fun scheduleRecovery(id: String, userInitiated: Boolean = false) {
        val existing = jobs.getPendingJob(RECOVERY_JOB)
        if (existing?.extras?.getString(PENDING) == id &&
            (!userInitiated || Build.VERSION.SDK_INT < 34 || existing.isUserInitiated)) return
        fun builder() = JobInfo.Builder(RECOVERY_JOB, ComponentName(this, SyncService::class.java))
            .setExtras(PersistableBundle().apply { putString(PENDING, id) })
            .setBackoffCriteria(DELAY, JobInfo.BACKOFF_POLICY_EXPONENTIAL).setPersisted(true)
        if (userInitiated && Build.VERSION.SDK_INT >= 34 &&
            getSystemService(android.net.ConnectivityManager::class.java).activeNetwork != null) {
            val transfer = builder().setUserInitiated(true)
                .setRequiredNetwork(android.net.NetworkRequest.Builder().build()).build()
            if (runCatching { jobs.schedule(transfer) }.getOrNull() == JobScheduler.RESULT_SUCCESS) return
        }
        val info = builder().setMinimumLatency(DELAY).build()
        if (jobs.schedule(info) != JobScheduler.RESULT_SUCCESS) Log.w("KoeMemoSync", "Could not schedule sync recovery")
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val id = params.extras.getString(PENDING) ?: return false
        if (prefs.getString(PENDING, null) != id) return false
        job = params
        if (Build.VERSION.SDK_INT >= 34) {
            createChannel()
            setNotification(params, 1, notification(prefs.getString("status", null) ?: getString(R.string.sync_watch)),
                JOB_END_NOTIFICATION_POLICY_REMOVE)
        }
        if (owner === this) return true // The foreground transfer already owns this session.
        begin(id, restored = true)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (job == null || job?.extras?.getString(PENDING) != params.extras.getString(PENDING)) return false
        job = null
        if (prefs.getString(PENDING, null) != params.extras.getString(PENDING)) return false
        if (Build.VERSION.SDK_INT >= 31 && params.stopReason == JobParameters.STOP_REASON_USER) {
            pauseRequested()
            return false
        }
        if (!foreground && owner === this) stopTransfer()
        return prefs.getString(PENDING, null) == params.extras.getString(PENDING)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == PAUSE) {
            val requested = intent.data?.lastPathSegment
            if (requested != null && requested != prefs.getString(PENDING, null)) {
                if (!running) stopSelf(startId)
                return if (running && !stopping) START_STICKY else START_NOT_STICKY
            }
            pauseRequested()
            jobs.cancel(RECOVERY_JOB)
            if (!running) stopSelf(startId)
        } else {
            val pending = prefs.getString(PENDING, null)
            if ((intent == null || intent.action == RESUME) && pending == null) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
            val id = pending ?: UUID.randomUUID().toString()
            if (pending == null && !prefs.edit().putString(PENDING, id).commit()) {
                publish("无法保存同步任务", SyncPhase.FAILED)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            scheduleRecovery(id, userInitiated = intent != null && intent.action != RESUME)
            createChannel()
            try {
                startForeground(1, notification("正在查找手表"), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                foreground = true
            } catch (e: IllegalStateException) {
                Log.w("KoeMemoSync", "Foreground start deferred to scheduled sync", e)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            if (owner !== this) begin(id, pending != null)
        }
        return if (running && stopped.count != 0L) START_STICKY else START_NOT_STICKY
    }

    private fun createChannel() {
        notifications.createNotificationChannel(NotificationChannel("transfer", getString(R.string.sync_channel), NotificationManager.IMPORTANCE_LOW))
    }

    private fun begin(id: String, restored: Boolean) {
        session = id
        stopped = CountDownLatch(1)
        owner = this
        createChannel()
        val message = if (restored) "正在恢复同步" else "正在查找手表"
        publish(message, SyncPhase.DISCOVER)
        Log.i("KoeMemoSync", "session=$id side=phone restored=$restored scheduled=${!foreground}")
        worker.execute(::transfer)
    }

    private fun notification(message: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, LibraryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val pause = prefs.getString(PENDING, null)?.let { id ->
            val action = Intent(this, SyncService::class.java).setAction(PAUSE)
                .setData(android.net.Uri.Builder().scheme("koememo").authority("sync").appendPath(id).build())
            PendingIntent.getService(this, 1, action, flags)
        }
        return watchSyncNotification(this, message, completedEntries, if (stage == "receive") catalogSize else 0, open, pause.takeUnless { stopping })
    }

    private fun publish(message: String, phase: SyncPhase) {
        getSharedPreferences("sync_state", MODE_PRIVATE).edit().putString("status", message)
            .putString(PHASE, phase.name).putBoolean("active", running).apply()
        if (running) notifications.notify(1, notification(message))
    }

    private fun progressMessage(message: String, phase: SyncPhase = SyncPhase.TRANSFER) {
        val token = stopped
        main.post {
            if (owner === this && stopped === token && token.count != 0L) publish(message, phase)
        }
    }

    private fun checkActive() = check(stopped.count != 0L) { "已暂停" }
    private fun pauseRequested() {
        prefs.edit().remove(PENDING).commit()
        stopTransfer()
        publish(getString(if (running) R.string.sync_pausing else R.string.sync_paused), SyncPhase.PAUSED)
        Log.i("KoeMemoSync", "side=phone reason=user_pause")
    }

    private fun stopTransfer() {
        stopped.countDown()
        connections?.cancel()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w("KoeMemoSync", "reason=system_time_limit")
        stopTransfer()
        foreground = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() {
        destroyed = true
        stopTransfer()
        if (owner === this) {
            owner = null
            if (prefs.contains(PENDING)) publish(getString(R.string.sync_wait_background), SyncPhase.WAITING)
            else publish(getString(R.string.sync_paused), SyncPhase.PAUSED)
        }
        super.onDestroy()
    }

    private fun transfer() {
        var message = getString(R.string.sync_paused)
        var completed = false
        var retainTask = false
        for (attempt in 0..3) {
            val metrics = if (PhoneExperiments.collectMetrics(this)) SyncMetrics(this, "phone", session) else null
            var outcome = "interrupted"
            try {
                checkActive()
                stage = "discover"
                segment = "-"
                bytes = 0
                var closedDuringTransfer = false
                var count = receive(session, metrics, attempt) { closedDuringTransfer = true }
                if (closedDuringTransfer) {
                    checkActive()
                    // One bounded catch-up after the first channel closes. A recording that
                    // keeps growing cannot hold this user-initiated job open indefinitely.
                    count = receive(session, metrics, attempt)
                }
                completed = true
                outcome = "completed"
                message = "同步完成，已校验 ${count} 段"
                Log.i("KoeMemoSync", "session=$session side=phone reason=completed count=$count")
                break
            } catch (e: Exception) {
                val cause = e
                val retry = cause is WatchUnavailable || cause is PeerConnectionException ||
                    cause is EOFException || cause is TimeoutException || cause is java.net.SocketException ||
                    cause is java.net.SocketTimeoutException || cause is javax.net.ssl.SSLException || WearPeers.isChannelFailure(cause)
                val paused = stopped.count == 0L
                val reason = when {
                    paused -> "paused"
                    else -> cause.message ?: cause.javaClass.simpleName
                }
                Log.w("KoeMemoSync", "session=$session side=phone reason=$reason stage=$stage segment=$segment bytes=$bytes attempt=$attempt", e)
                outcome = if (paused) "paused" else cause.javaClass.simpleName
                if (paused) break
                if (!retry || attempt == 3) {
                    retainTask = retry
                    message = if (retry) getString(R.string.sync_wait_background) else "同步失败，可重试：" + (cause.message ?: reason)
                    break
                }
                progressMessage("连接中断，正在等待重试（${attempt+1}/3）", SyncPhase.WAITING)
                metrics?.enter("backoff")
                if (stopped.await(2L shl attempt, TimeUnit.SECONDS)) {
                    outcome = "paused"
                    break
                }
            } finally {
                metrics?.finish(outcome)
            }
        }
        if (stopped.count == 0L) {
            Log.i("KoeMemoSync", "session=$session side=phone reason=stopped stage=$stage segment=$segment bytes=$bytes")
        }
        main.post {
            if (!destroyed && owner === this) {
                val pending = prefs.getString(PENDING, null)
                if (pending != null && pending != session && (foreground || job?.extras?.getString(PENDING) == pending)) {
                    begin(pending, restored = false)
                    return@post
                }
                val stillPending = pending == session
                val retry = stillPending && (retainTask || stopped.count == 0L)
                if (stillPending && !retry) prefs.edit().remove(PENDING).commit()
                owner = null
                when {
                    retry -> publish(getString(R.string.sync_wait_background), SyncPhase.WAITING)
                    stopped.count == 0L -> publish(getString(R.string.sync_paused), SyncPhase.PAUSED)
                    completed -> publish(message, SyncPhase.COMPLETE)
                    else -> publish(message, SyncPhase.FAILED)
                }
                val params = job
                job = null
                if (params != null) jobFinished(params, retry)
                else if (retry) scheduleRecovery(session)
                if (!prefs.contains(PENDING)) jobs.cancel(RECOVERY_JOB)
                if (foreground) stopForeground(STOP_FOREGROUND_REMOVE) else notifications.cancel(1)
                foreground = false
                stopSelf()
            }
        }
    }

    private fun receive(session: String, metrics: SyncMetrics?, attempt: Int, changed: () -> Unit = {}): Int {
        val started = android.os.SystemClock.elapsedRealtime()
        val progress = TransferProgress(android.os.SystemClock::elapsedRealtime)
        fun enter(phase: String) {
            progress.enter(phase)
            stage = phase
            metrics?.enter(phase)
        }
        metrics?.transport = "wear_data_layer"
        enter("discover")
        val peers = WearPeers(this, ::checkActive)
        val capabilities = peers.capabilities()
        val nodes = capabilities[CAPABILITY].orEmpty()
        if (nodes.isEmpty()) throw WatchUnavailable()
        val watch = nodes.singleOrNull() ?: error("请仅连接一台手表")
        val routedAttempt = attempt == 0 || attempt == 2
        val delta = routedAttempt && watch in capabilities[P2P_DELTA_CAPABILITY].orEmpty()
        val routeHints = delta || (routedAttempt && watch in capabilities[P2P_ROUTED_CAPABILITY].orEmpty())
        val upgrade = routeHints || (attempt == 0 && watch in capabilities[P2P_CAPABILITY].orEmpty())
        val withContext = upgrade || watch in capabilities[CONTEXT_CAPABILITY].orEmpty()
        val withTimeline = withContext || watch in capabilities[TIMELINE_CAPABILITY].orEmpty()
        val withReceipts = withTimeline || watch in capabilities[RECEIPTS_CAPABILITY].orEmpty()
        val withSession = watch in capabilities[SESSION_CAPABILITY].orEmpty()
        val path = when {
            delta -> "$P2P_DELTA_CHANNEL/$session"
            routeHints -> "$P2P_ROUTED_CHANNEL/$session"
            upgrade -> "$P2P_CHANNEL/$session"
            withContext -> "$CONTEXT_CHANNEL/$session"
            withTimeline -> "$TIMELINE_CHANNEL/$session"
            withReceipts -> "$RECEIPTS_CHANNEL/$session"
            withSession -> "$CHANNEL/$session"
            else -> CHANNEL
        }
        enter("open")
        val attemptConnections = TransferConnections(closer) { Log.w("KoeMemoSync", "Transport close failed", it) }
        connections = attemptConnections
        val watchdog = java.util.Timer("sync-channel-progress", true)
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        try {
            checkActive()
            val channel = attemptConnections.attach(peers.open(watch, path))
            checkActive()
            enter("streams")
            watchdog.schedule(object : java.util.TimerTask() {
                override fun run() {
                    if (progress.expired(120_000L)) {
                        cancel()
                        timedOut.set(true)
                        Log.w("KoeMemoSync", "session=$session side=phone idle_timeout phase=${progress.stage}")
                        attemptConnections.cancel()
                    }
                }
            }, 10_000L, 10_000L)
            var input = DataInputStream(channel.input().buffered())
            var output = DataOutputStream(channel.output().buffered())
            enter("catalog_header")
            progressMessage(getString(R.string.sync_wait_catalog))
            val nodeDirectory = File(File(filesDir, "audio"), watch.toByteArray().joinToString("") { "%02x".format(it) })
            val checkpoint = if (delta) File(cacheDir, "incoming-v3-" + nodeDirectory.name + ".index") else null
            enter("catalog_entries")
            val catalog = IncomingCatalog.read(input, output, nodeDirectory, checkpoint, withReceipts) { progress.advanced(0) }
            val entries = catalog.pending
            val count = catalog.items.size
            Log.i("KoeMemoSync", "session=$session incremental=${catalog.incremental} changes=${catalog.changes} count=$count catalog_ms=${android.os.SystemClock.elapsedRealtime() - started}")
            var route = getString(R.string.sync_route_wear)
            if (upgrade) {
                enter("negotiate")
                val remainingBytes = catalog.remainingBytes
                val peer = WifiPeer.host(this, input, output, remainingBytes >= 8L * 1024 * 1024, routeHints,
                    deferDeclineFlush = delta && remainingBytes in 1 until 8L * 1024 * 1024)
                if (peer != null) {
                    attemptConnections.attach(peer)
                    metrics?.transport = "wifi_tls"
                    checkActive()
                    input = DataInputStream(peer.input().buffered())
                    output = DataOutputStream(peer.output().buffered())
                    route = getString(R.string.sync_route_wifi)
                }
            }
            Log.i("KoeMemoSync", "session=$session route=$route attempt=$attempt upgrade=$upgrade routeHints=$routeHints")
            val observed = System.currentTimeMillis()
            var published = false
            fun publishCatalog() {
                if (published) return
                try { catalog.save(observed) }
                catch (e: IOException) { Log.w("KoeMemoSync", "无法保存本次清单", e) }
                published = true
                libraryChanged.postValue(Unit)
            }
            // Warm updates overlap local metadata I/O with the first transfer. Until
            // then the old cursor remains valid and a disconnect simply replays the delta.
            if (!catalog.incremental || catalog.remainingBytes == 0L) publishCatalog()
            var firstRequest = true
            var firstBytes = true
            Log.i("KoeMemoSync", "session=$session receipts=$withReceipts first=${entries.firstOrNull()?.item?.name}")
            var lastRequest = android.os.SystemClock.elapsedRealtime()
            var reused = 0
            val verifier = Sha256Reader()
            catalogSize = count
            entries.forEachIndexed { position, entry ->
                completedEntries = position
                val item = entry.item
                checkActive()
                enter("verify_local")
                segment = item.name
                bytes = 0
                val target = entry.target
                val done = entry.verified(verifier)
                // A size-offset request also keeps the peer alive during a long local audit.
                if (done && entry.acknowledged && android.os.SystemClock.elapsedRealtime() - lastRequest < 30_000L) {
                    reused++
                    return@forEachIndexed
                }
                val dir = requireNotNull(target.parentFile)
                check(dir.isDirectory || dir.mkdirs())
                val part = entry.part
                if (part.length() > item.size) check(part.delete())
                val offset = if (done) item.size else part.length()
                bytes = offset
                if (firstRequest && offset < item.size) {
                    firstRequest = false
                    Log.i("KoeMemoSync", "session=$session first_request=${entry.index} offset=$offset first_request_ms=${android.os.SystemClock.elapsedRealtime() - started}")
                }
                enter("receive")
                progressMessage(getString(R.string.sync_route_progress, route, position + 1, count))
                output.writeInt(entry.index); output.writeLong(offset); output.flush()
                if (!done) {
                    check(dir.usableSpace > item.size-offset) { "手机存储空间不足" }
                    FileOutputStream(part,true).use {
                        copyExactly(input,it,item.size-offset) { n ->
                            if (firstBytes) {
                                firstBytes = false
                                Log.i("KoeMemoSync", "session=$session first_bytes_ms=${android.os.SystemClock.elapsedRealtime() - started}")
                                publishCatalog()
                            }
                            progress.advanced(n)
                            bytes += n
                            metrics?.copied(n)
                        }
                        enter("fsync")
                        it.fd.sync()
                    }
                    enter("verify_hash")
                    if (part.inputStream().use(verifier::read) != item.hash) { check(part.delete()); error("校验失败，请重试") }
                    android.system.Os.rename(part.path,target.path)
                    dev.koememo.phone.transcription.infrastructure.offline.TranscriptionQueue.published(
                        this, directory = requireNotNull(target.parentFile))
                    libraryChanged.postValue(Unit)
                }
                enter("ack")
                output.writeUTF(item.hash); output.flush()
                metrics?.confirmed(offset, item.size)
                lastRequest = android.os.SystemClock.elapsedRealtime()
            }
            publishCatalog()
            output.writeInt(-1)
            val knownTimelines = mutableSetOf<String>()
            if (delta) for (id in catalog.sessions.sorted()) {
                checkActive()
                val file = File(File(nodeDirectory, id), TimelineJournal.FILE)
                val digest = if (file.isFile) file.sha256() else ""
                if (digest.isNotEmpty()) knownTimelines.add(id)
                output.writeUTF(digest)
                progress.advanced(0)
            }
            output.flush()
            if (withTimeline) {
                enter("timeline")
                progressMessage(getString(R.string.sync_read_timeline))
                val remaining = catalog.sessions.toMutableSet()
                require(input.readInt() == remaining.size)
                repeat(remaining.size) {
                    checkActive()
                    val id = input.readUTF()
                    require(remaining.remove(id))
                    if (delta && !input.readBoolean()) {
                        require(id in knownTimelines)
                        return@repeat
                    }
                    TimelineTransfer.receive(input, File(nodeDirectory, id)) {
                        checkActive()
                        progress.advanced(0)
                    }
                    dev.koememo.phone.transcription.infrastructure.offline.TranscriptionQueue.timelinePublished(
                        this, directory = File(nodeDirectory, id))
                }
                libraryChanged.postValue(Unit)
                output.writeBoolean(true)
                output.flush()
            }
            check(input.readBoolean()) { "手表未确认完成，请重试" }
            if (delta && input.readBoolean()) changed()
            enter("completed")
            Log.i("KoeMemoSync", "session=$session reused_receipts=$reused count=$count")
            return count
        } catch (e: Exception) {
            if (timedOut.get()) throw TimeoutException("手机等待同步进展超时：$stage").apply { initCause(e) }
            throw e
        } finally {
            catalogSize = 0
            watchdog.cancel()
            attemptConnections.finish()
            connections = null
        }
    }
}
