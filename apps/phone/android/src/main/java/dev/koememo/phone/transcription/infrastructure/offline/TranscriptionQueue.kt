package dev.koememo.phone.transcription.infrastructure.offline

import io.github.bardielz.fieldsignalkit.runtime.TaskState
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import dev.koememo.phone.TranscriptionJob
import dev.koememo.phone.sessions.infrastructure.WatchRecordingIndex
import dev.koememo.phone.transcription.application.AsrLanes
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun transcriptionScope(path: String, watchRun: String?) = watchRun?.let { "$path#$it" } ?: path

internal data class TranscriptionTarget(val file: File, val watchRun: String?)

internal data class TranscriptionTask(val job: Int, val token: String, val path: String, val engine: String,
                                      val charging: Boolean, val priority: Boolean = false, val watchRun: String? = null,
                                      val state: TaskState = TaskState.QUEUED, val retries: Int = 0) {
    fun matches(choice: AsrChoice) = AsrChoice.known(engine)?.family == choice.family
    val pending get() = state == TaskState.QUEUED || state == TaskState.WAIT_AUDIO || state == TaskState.WAIT_MODEL
    fun wake(event: TaskState) = if (state == event && (state == TaskState.WAIT_AUDIO || state == TaskState.WAIT_MODEL))
        copy(state = TaskState.QUEUED, retries = 0) else this
    val statusScope get() = transcriptionScope(path, watchRun)
    fun resumeLateAudio(tokens: Set<String>) =
        if (watchRun != null && state == TaskState.COMPLETE && token in tokens) copy(state = TaskState.QUEUED, retries = 0)
        else this
    fun covers(target: String, run: String? = null) = watchRun == run && (path == target || (run == null && File(target).parent == path))
    fun overlaps(other: TranscriptionTask) = path == other.path || File(other.path).parent == path || File(path).parent == other.path
}

internal fun transcriptionPlan(tasks: List<TranscriptionTask>, capacity: Int,
                               charging: Boolean = true): List<TranscriptionTask> {
    val planned = mutableListOf<TranscriptionTask>()
    for (task in tasks.filter { it.state == TaskState.QUEUED }.sortedWith(compareBy<TranscriptionTask> { it.charging && !charging }.thenByDescending { it.priority })) {
        if (planned.size >= capacity) break
        if (planned.none { it.overlaps(task) }) planned += task
    }
    return planned
}

/** Main-thread coordinator. Persist user intent before asking JobScheduler to admit or stop a job. */
internal object TranscriptionQueue {
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private fun prefs(c: Context) = c.getSharedPreferences("transcription-job", Context.MODE_PRIVATE)
    private fun scheduler(c: Context) = c.getSystemService(JobScheduler::class.java)
    private val componentName = TranscriptionJob::class.java.name

    fun tasks(c: Context) = entries(c).filter { it.pending }

    fun entries(c: Context): List<TranscriptionTask> {
        val stored = prefs(c).getString("batch_v1", null)
        if (stored != null) {
            val array = JSONArray(stored)
            return List(array.length()) { i ->
                val row = array.getJSONObject(i)
                TranscriptionTask(row.getInt("job"), row.getString("token"), row.getString("path"),
                    row.getString("engine"), row.getBoolean("charging"), row.optBoolean("priority"), row.optString("watch_run").takeIf { it.isNotEmpty() },
                    TaskState.entries.find { it.name == row.optString("state") } ?: TaskState.QUEUED, row.optInt("retries"))
            }
        }
        val request = prefs(c).getString("request", null) ?: return emptyList()
        val legacy = scheduler(c).getPendingJob(42017) ?: return recoverLegacy(c, request)
        val e = legacy.extras
        val token = e.getString("id") ?: return emptyList()
        if (request != token) return emptyList()
        val path = e.getString("scope") ?: return emptyList()
        return listOf(TranscriptionTask(42017, token, File(path).canonicalPath,
            e.getString("engine") ?: AsrModel.ID, legacy.isRequireCharging, watchRun = e.getString("watch_run")))
    }

    // Some Android builds remove the JobInfo during an APK update. Older installs kept the
    // requested token and a per-recording status. Resume only an unambiguous unfinished request.
    private fun recoverLegacy(c: Context, request: String): List<TranscriptionTask> {
        val root = File(c.filesDir, "audio").canonicalFile
        val candidates = prefs(c).all.mapNotNull { (key, value) ->
            if (!key.startsWith("message:") || value !is String) return@mapNotNull null
            if (!(value == "等待系统调度" || value == "queued_charging" || value.startsWith("正在转写 ") ||
                    value.startsWith("系统暂缓"))) return@mapNotNull null
            val detail = key.removePrefix("message:")
            val start = detail.indexOf('/')
            if (start < 0) return@mapNotNull null
            val file = File(detail.substring(start)).canonicalFile
            if (!file.exists() || file == root || !file.toPath().startsWith(root.toPath())) return@mapNotNull null
            val model = detail.take(start).removeSuffix(":")
            val choice = if (model.isEmpty()) AsrChoice.legacy else AsrChoice.choices.find { it.key == model } ?: return@mapNotNull null
            TranscriptionTask(42017, request, file.path, choice.key, OfflineTranscriptionJob.chargingOnly(c))
        }
        return listOfNotNull(candidates.singleOrNull())
    }

    private fun save(c: Context, tasks: List<TranscriptionTask>) {
        val data = JSONArray()
        for (task in tasks) data.put(JSONObject().put("job", task.job).put("token", task.token)
            .put("path", task.path).put("engine", task.engine).put("charging", task.charging).put("priority", task.priority).put("watch_run", task.watchRun)
            .put("state", task.state.name).put("retries", task.retries))
        check(prefs(c).edit().putString("batch_v1", data.toString()).remove("request").commit())
    }

    fun plan(c: Context, tasks: List<TranscriptionTask>) =
        transcriptionPlan(tasks.filter { AsrChoice.known(it.engine) != null }, AsrLanes.offlineCapacity,
            c.getSystemService(BatteryManager::class.java).isCharging)

    fun reconcile(c: Context) {
        val first = app == null
        if (first) {
            app = c.applicationContext
            c.applicationContext.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    reconcile(context)
                    OfflineTranscriptionJob.notifyChange(null)
                }
            }, IntentFilter(Intent.ACTION_POWER_CONNECTED).apply { addAction(Intent.ACTION_POWER_DISCONNECTED) })
            AsrLanes.changed = { main.post { app?.let { reconcile(it); OfflineTranscriptionJob.notifyChange(null) } } }
        }
        if (first) {
            // Reconcile a publication interrupted between filesystem rename and its notification.
            val rows = entries(c)
            val restored = rows.map { task ->
                when (task.state) {
                    TaskState.WAIT_AUDIO -> task.wake(TaskState.WAIT_AUDIO)
                    TaskState.WAIT_MODEL -> if (AsrChoice.known(task.engine)?.family?.installed(c) == true)
                        task.wake(TaskState.WAIT_MODEL) else task
                    else -> task
                }
            }
            if (rows != restored) save(c, restored)
        }
        val tasks = tasks(c)
        if (tasks.isNotEmpty() && !prefs(c).contains("batch_v1")) save(c, tasks)
        val desired = plan(c, tasks)
        val jobs = scheduler(c)
        val scheduled = jobs.allPendingJobs.filter { it.service.className == componentName }
        for (job in scheduled) if (desired.none { it.token == job.extras.getString("id") }) {
            OfflineTranscriptionJob.yieldTask(job.extras.getString("id"))
            jobs.cancel(job.id)
        }
        for (task in desired) if (scheduled.none { it.id == task.job && it.extras.getString("id") == task.token }) {
            val extras = PersistableBundle().apply {
                task.watchRun?.let { putString("watch_run", it) }
                putString("scope", task.path); putString("engine", task.engine); putString("id", task.token)
            }
            val job = JobInfo.Builder(task.job, ComponentName(c, TranscriptionJob::class.java))
                .setExtras(extras).setPersisted(true).setRequiresCharging(task.charging).setMinimumLatency(0).build()
            check(jobs.schedule(job) == JobScheduler.RESULT_SUCCESS) { "系统未接受转写任务" }
        }
    }

    fun enqueue(c: Context, files: List<File>, choice: AsrChoice, priority: Boolean, watchRun: String? = null) =
        enqueueTargets(c, files.map { TranscriptionTarget(it, watchRun) }, choice, priority)

    fun enqueueTargets(c: Context, targets: List<TranscriptionTarget>, choice: AsrChoice, priority: Boolean): Int {
        val queue = entries(c).toMutableList()
        val count = queue.count { it.pending }
        for ((file, watchRun) in targets) {
            val path = file.canonicalPath
            var index = queue.indexOfFirst { it.matches(choice) && it.path == path && it.watchRun == watchRun }
            if (index >= 0 && queue[index].state != TaskState.QUEUED) {
                queue.removeAt(index)
                index = -1
            }
            if (index < 0) {
                val uuid = UUID.randomUUID()
                var id = 0x4b000000 or (uuid.hashCode() and 0x00ffffff)
                while (queue.any { it.job == id }) id++
                queue.add(TranscriptionTask(id, uuid.toString(), path, choice.key, OfflineTranscriptionJob.chargingOnly(c), watchRun = watchRun))
                index = queue.lastIndex
            }
            if (priority) for (i in queue.indices) queue[i] = queue[i].copy(priority = i == index)
        }
        save(c, queue)
        reconcile(c)
        OfflineTranscriptionJob.notifyChange(null)
        return queue.count { it.pending } - count
    }

    fun retry(c: Context, token: String, retries: Int) {
        save(c, entries(c).map { if (it.token == token) it.copy(retries = retries) else it })
    }

    private val revisions = java.util.concurrent.ConcurrentHashMap<String, Long>()
    fun audioVersion(path: String) = revisions[path] ?: 0L

    fun remove(c: Context, token: String) = finish(c, token, TaskState.PAUSED)

    fun finish(c: Context, token: String, state: TaskState, retries: Int = 0) {
        val rows = entries(c)
        if (rows.none { it.token == token && it.pending }) return
        save(c, rows.map { if (it.token == token) it.copy(state = state, priority = false, retries = retries) else it })
        reconcile(c)
        OfflineTranscriptionJob.notifyChange(null)
    }

    /** Called off the main thread after the verified timeline has been atomically replaced. */
    fun timelinePublished(context: Context, directory: File) {
        val c = context.applicationContext
        published(c, directory)
        val runs by lazy { WatchRecordingIndex().runs(directory).associateBy { it.id } }
        val tokens = entries(c).mapNotNullTo(hashSetOf()) { task ->
            if (task.path != directory.path || task.state != TaskState.COMPLETE || task.watchRun == null)
                return@mapNotNullTo null
            val run = runs[task.watchRun] ?: return@mapNotNullTo null
            val model = AsrChoice.known(task.engine)?.family?.modelId ?: return@mapNotNullTo null
            val ledger = TaskLedger(c.filesDir, task.statusScope, model, task.token)
            task.token.takeIf { ledger.hasLateAudio(run.files) }
        }
        if (tokens.isNotEmpty()) main.post {
            val rows = entries(c)
            val next = rows.map { it.resumeLateAudio(tokens) }
            if (next != rows) {
                save(c, next)
                reconcile(c)
                OfflineTranscriptionJob.notifyChange(null)
            }
        }
    }

    // Input publication, never a timer, wakes a missing-input request. Pause and failure remain sticky.
    private val pendingSignals = mutableMapOf<File, Runnable>()
    fun published(context: Context, directory: File? = null, model: String? = null) {
        val c = context.applicationContext
        if (directory != null) revisions.merge(directory.path, 1L, Long::plus)
        main.post {
            if (directory != null) {
                // A sync burst may publish hundreds of files. Wake once per directory per burst.
                pendingSignals.remove(directory)?.let(main::removeCallbacks)
                val signal = Runnable {
                    pendingSignals.remove(directory)
                    resumeWaiting(c, directory, null)
                }
                pendingSignals[directory] = signal
                main.postDelayed(signal, 1000)
            } else resumeWaiting(c, null, model)
        }
    }

    private fun resumeWaiting(c: Context, directory: File?, model: String?) {
        val rows = entries(c)
        val next = rows.map { task ->
            when {
                directory != null && (task.path == directory.path || File(task.path).parent == directory.path) -> task.wake(TaskState.WAIT_AUDIO)
                model != null && AsrChoice.known(task.engine)?.family?.modelId == model -> task.wake(TaskState.WAIT_MODEL)
                else -> task
            }
        }
        if (rows != next) {
            save(c, next)
            reconcile(c)
            OfflineTranscriptionJob.notifyChange(null)
        }
    }
}
