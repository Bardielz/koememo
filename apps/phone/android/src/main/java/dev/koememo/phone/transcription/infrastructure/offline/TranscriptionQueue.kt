package dev.koememo.phone.transcription.infrastructure.offline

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
import dev.koememo.phone.transcription.application.AsrLanes
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun transcriptionScope(path: String, watchRun: String?) = watchRun?.let { "$path#$it" } ?: path

internal data class TranscriptionTarget(val file: File, val watchRun: String?)

internal data class TranscriptionTask(val job: Int, val token: String, val path: String, val engine: String,
                                      val charging: Boolean, val priority: Boolean = false, val watchRun: String? = null) {
    val statusScope get() = transcriptionScope(path, watchRun)
    fun covers(target: String, run: String? = null) = watchRun == run && (path == target || (run == null && File(target).parent == path))
    fun overlaps(other: TranscriptionTask) = path == other.path || File(other.path).parent == path || File(path).parent == other.path
}

internal fun transcriptionPlan(tasks: List<TranscriptionTask>, capacity: Int,
                               charging: Boolean = true): List<TranscriptionTask> {
    val planned = mutableListOf<TranscriptionTask>()
    for (task in tasks.sortedWith(compareBy<TranscriptionTask> { it.charging && !charging }.thenByDescending { it.priority })) {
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

    fun tasks(c: Context): List<TranscriptionTask> {
        val stored = prefs(c).getString("batch_v1", null)
        if (stored != null) {
            val array = JSONArray(stored)
            return List(array.length()) { i ->
                val row = array.getJSONObject(i)
                TranscriptionTask(row.getInt("job"), row.getString("token"), row.getString("path"),
                    row.getString("engine"), row.getBoolean("charging"), row.optBoolean("priority"), row.optString("watch_run").takeIf { it.isNotEmpty() })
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
            .put("path", task.path).put("engine", task.engine).put("charging", task.charging).put("priority", task.priority).put("watch_run", task.watchRun))
        check(prefs(c).edit().putString("batch_v1", data.toString()).remove("request").commit())
    }

    fun plan(c: Context, tasks: List<TranscriptionTask>) =
        transcriptionPlan(tasks.filter { AsrChoice.known(it.engine) != null }, AsrLanes.offlineCapacity,
            c.getSystemService(BatteryManager::class.java).isCharging)

    fun reconcile(c: Context) {
        if (app == null) {
            app = c.applicationContext
            c.applicationContext.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    reconcile(context)
                    OfflineTranscriptionJob.notifyChange(null)
                }
            }, IntentFilter(Intent.ACTION_POWER_CONNECTED).apply { addAction(Intent.ACTION_POWER_DISCONNECTED) })
            AsrLanes.changed = { main.post { app?.let { reconcile(it); OfflineTranscriptionJob.notifyChange(null) } } }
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
        val queue = tasks(c).toMutableList()
        val count = queue.size
        for ((file, watchRun) in targets) {
            val path = file.canonicalPath
            var index = queue.indexOfFirst { it.engine == choice.key && it.covers(path, watchRun) }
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
        return queue.size - count
    }

    fun remove(c: Context, token: String) {
        val tasks = tasks(c)
        if (tasks.none { it.token == token }) return
        save(c, tasks.filterNot { it.token == token })
        reconcile(c)
        OfflineTranscriptionJob.notifyChange(null)
    }
}
