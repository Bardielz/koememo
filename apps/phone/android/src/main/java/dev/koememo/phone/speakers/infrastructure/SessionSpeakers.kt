package dev.koememo.phone.speakers.infrastructure

import dev.koememo.phone.sessions.infrastructure.scopedKey
import dev.koememo.phone.sessions.infrastructure.requireRun
import dev.koememo.phone.transcription.application.InferenceCoordinator
import io.github.bardielz.fieldsignalkit.runtime.Workload
import android.content.Context
import android.os.SystemClock
import androidx.work.*
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import java.io.File
import java.util.concurrent.CancellationException

/** A session references one analysis namespace. IDs and names stay together in their original store. */
internal class SessionSpeakers(val context: Context, val directory: File, val run: String? = null) {
    private val key = scopedKey(directory.canonicalFile.relativeTo(File(context.filesDir, "audio").canonicalFile).path
        .also { require(it.isNotBlank() && !it.startsWith("..")) }, run)
    private val prefs = context.getSharedPreferences("speaker-timelines", Context.MODE_PRIVATE)
    val workName = "speaker-analysis/$key"
    var automatic: Boolean
        get() = prefs.getBoolean("auto/$key", false)
        set(value) { prefs.edit().putBoolean("auto/$key", value).apply() }

    fun method(): SpeakerMethod = synchronized(selectionLock) {
        prefs.getString(key, null)?.let { return SpeakerMethod.valueOf(it) }
        // Prefer existing named timelines, then finished/partial analyses, then installed engines.
        val chosen = SpeakerMethod.entries.maxBy { method ->
            val folder = File(File(context.filesDir, method.storeRoot), key)
            listOf("names.json", "analysis.json", "window.json").map { File(folder, it).exists() }.let {
                (if (it[0]) 8 else 0) + (if (it[1]) 4 else 0) + (if (it[2]) 2 else 0) +
                    (if (method.directory(context).isDirectory) 1 else 0)
            }
        }
        select(chosen)
        chosen
    }
    fun select(method: SpeakerMethod) { prefs.edit().putString(key, method.name).apply() }
    fun start(sharePcm: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<SessionSpeakerWorker>()
            .setInputData(workDataOf("directory" to directory.canonicalPath, "method" to method().name, "run" to run, "share" to sharePcm)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName, ExistingWorkPolicy.KEEP, request)
    }
    fun stop() { WorkManager.getInstance(context).cancelUniqueWork(workName) }
    fun observe() = WorkManager.getInstance(context).getWorkInfosForUniqueWorkLiveData(workName)
    companion object { private val selectionLock = Any() }
}

class SessionSpeakerWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    private class YieldSpeaker : Exception()
    override fun doWork(): Result {
        val directory = File(requireNotNull(inputData.getString("directory")))
        val method = SpeakerMethod.valueOf(requireNotNull(inputData.getString("method")))
        val run = inputData.getString("run")
        val store = SpeakerStore(applicationContext, directory, method, run)
        if (!InferenceCoordinator.tryAcquire(Workload.SPEAKERS)) return Result.retry()
        val deadline = SystemClock.elapsedRealtime() + 8 * 60_000
        return try {
            val data = store.analysis()
            val scope = directory.requireRun(run)
            val clips = loadAudioSession(directory, run = scope).clips
            require(clips.none { it.hashMismatch }) { "音频校验失败，请重新同步" }
            if (scope != null && clips.size < scope.files.size)
                return Result.failure(workDataOf("error" to applicationContext.getString(dev.koememo.phone.R.string.run_wait_remaining)))
            val todo = clips.filter { SpeakerStore.turns(data, it) == null }
            if (todo.isEmpty()) return Result.success()
            var saved = clips.size - todo.size
            var firstError: String? = null
            method.open(applicationContext).use { engine ->
                for (clip in todo) {
                    if (InferenceCoordinator.liveWaiting || SystemClock.elapsedRealtime() >= deadline) return Result.retry()
                    if (isStopped) throw CancellationException()
                    val partial = store.partial(data, clip)
                    val profiles = SpeakerStore.profiles(partial ?: data)
                    val turns = partial?.let(SpeakerStore::decodeTurns).orEmpty().toMutableList()
                    val resume = partial?.getInt("endMs") ?: 0
                    fun progress(ms: Int) {
                        setProgressAsync(workDataOf("done" to saved, "total" to clips.size, "ms" to ms)).get()
                    }
                    progress(resume)
                    try {
                        readSpeakerAudio(clip, { isStopped }, inputData.getBoolean("share", false)) { pcm, offset ->
                            if (offset >= resume) {
                                turns += engine.window(pcm, offset, profiles) { isStopped }
                                if (isStopped) throw CancellationException()
                                val end = offset + pcm.size / 16
                                store.checkpoint(data, clip, end, turns, profiles)
                                progress(end)
                                if (InferenceCoordinator.liveWaiting) throw YieldSpeaker()
                            }
                        }
                    } catch (_: YieldSpeaker) {
                        return Result.retry()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: InterruptedException) {
                        throw e
                    } catch (e: Exception) {
                        if (firstError == null) firstError = clip.file.name + " · " + (e.localizedMessage ?: e.javaClass.simpleName)
                        continue
                    }
                    if (isStopped) throw CancellationException()
                    store.save(data, clip, turns, profiles)
                    saved++
                }
            }
            firstError?.let { Result.failure(workDataOf("error" to it.take(256))) } ?: Result.success()
        } catch (error: Exception) {
            Result.failure(workDataOf("error" to (error.localizedMessage ?: error.javaClass.simpleName).take(256)))
        } catch (error: LinkageError) {
            Result.failure(workDataOf("error" to error.javaClass.simpleName))
        } finally { InferenceCoordinator.release(Workload.SPEAKERS) }
    }
}
