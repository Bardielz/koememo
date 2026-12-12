package dev.koememo.phone.transcription.infrastructure.offline

import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.koememo.phone.transcription.application.AsrLanes
import dev.koememo.phone.R
import dev.koememo.phone.sessions.infrastructure.WatchRecordingIndex
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.transcription.infrastructure.InferenceMetrics
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** One resumable task per recording. Each native recognizer belongs to one worker. */
abstract class OfflineTranscriptionJob : JobService() {
    private class ModelOpenFailure(cause: Exception) : Exception(cause.localizedMessage, cause)
    private val main = Handler(Looper.getMainLooper())


    override fun onStartJob(params: JobParameters): Boolean {
        val scope = params.extras.getString(SCOPE) ?: return false
        val choice = AsrChoice.known(params.extras.getString("engine")) ?: return false
        val id = params.extras.getString("id") ?: return false
        TranscriptionQueue.reconcile(this)
        if (TranscriptionQueue.plan(this, TranscriptionQueue.tasks(this)).none { it.token == id }) return false
        val cancelled = AtomicBoolean()
        executing.put(id, cancelled)?.set(true)
        notifyChange(null)
        executor.execute { AsrLanes.offline { transcribe(params, id, scope, choice, cancelled) } }
        return true
    }

    private fun transcribe(params: JobParameters, id: String, scope: String, choice: AsrChoice, cancelled: AtomicBoolean) {

        var recognizer: PhoneRecognizer? = null
        var current: File? = null
        var memoryPressure = false
        var transcribed = false
        val metrics = if (PhoneExperiments.inferenceMetrics(this))
            InferenceMetrics(this, choice.key, java.util.UUID.randomUUID().toString()) else null
        metrics?.record("start")
        val watchRun = params.extras.getString("watch_run")
        val statusScope = transcriptionScope(scope, watchRun)
        fun publish(message: String?, file: File? = null) {
            main.post {
                if (executing[id] === cancelled && !cancelled.get()) {
                    if (message != null) record(this, statusScope, message, choice)
                    notifyChange(file)
                }
            }
        }
        val message = try {
            if (cancelled.get()) throw CancellationException()
            val target = File(scope)
            val directory = if (target.isDirectory) target else requireNotNull(target.parentFile)
            val run = watchRun?.let { id ->
                requireNotNull(WatchRecordingIndex().runs(directory).find { it.id == id }) { getString(R.string.watch_run_wait_timeline) }
            }
            val clips = loadAudioSession(directory, target.takeUnless { it == directory }, run).clips
            check(clips.isNotEmpty()) { "没有已同步的音频" }
            val failures = mutableListOf<String>()
            var remembered = false
            fun rememberVersion() {
                if (!remembered) {
                    rememberTranscript(scope, watchRun, choice)
                    remembered = true
                }
            }
            var previousContext: AcousticContext? = null
            for ((index, clip) in clips.withIndex()) {
                if (cancelled.get()) throw CancellationException()
                val inherited = previousContext
                previousContext = null
                current = clip.file
                // Identical audio hashes can occur in two different recordings.
                val lock = clipLocks[(clip.hash.hashCode() and Int.MAX_VALUE) % clipLocks.size]
                synchronized(lock) {
                    if (cancelled.get()) throw CancellationException()
                    try {
                        check(!clip.hashMismatch) { "音频校验失败，请重新同步" }
                        val transcript = LocalTranscription(this, clip, choice)
                        val data = transcript.snapshot()
                        if (!data.optBoolean("complete")) {
                            publish("正在转写 ${index + 1}/${clips.size} · ${clip.file.name}")
                            val engine = recognizer ?: load(choice, cancelled).also { recognizer = it }
                            val prior = clips.getOrNull(index - 1)
                            val context = if (prior != null && contiguousFiles(prior, clip) && data.getJSONArray("windows").length() == 0) {
                                inherited ?: restoreContext(prior, choice, PhoneExperiments.distantSpeech(this), cancelled)
                            } else null
                            previousContext = transcript.run(data, engine, cancelled::get, context) {
                                rememberVersion()
                                publish(null, clip.file)
                            }
                            transcribed = true
                        }
                        rememberVersion()
                    } catch (e: CancellationException) { throw e }
                    catch (e: ModelOpenFailure) { throw e }
                    catch (e: Exception) { failures.add("${clip.file.name} · ${e.localizedMessage}") }
                }
                publish(null, clip.file)
            }
            if (failures.isEmpty()) {
                if (run == null && transcribed && !cancelled.get()) {
                    val speakers = dev.koememo.phone.speakers.infrastructure.SessionSpeakers(this, directory)
                    if (speakers.automatic && speakers.method().directory(this).isDirectory) speakers.start()
                    dev.koememo.phone.transcription.infrastructure.lab.TranscriptReviewWorker.afterTranscription(this, target, choice)
                } else if (run != null && clips.size == run.files.size && !cancelled.get()) {
                    dev.koememo.phone.transcription.infrastructure.lab.RecordingOverviewWorker.enqueue(
                        this, directory, choice, run.id)
                }
                getString(if (run != null && clips.size < run.files.size) R.string.run_wait_remaining else R.string.run_transcription_complete)
            }
            else "完成 ${clips.size - failures.size}/${clips.size} 段，首个失败片段：${failures.first()}"
        } catch (_: CancellationException) { null }
        catch (e: ModelOpenFailure) {
            memoryPressure = e.cause is dev.koememo.phone.transcription.infrastructure.InsufficientModelMemory
            e.localizedMessage ?: "模型启动失败"
        }
        catch (e: Exception) { "转写中断 · ${current?.name.orEmpty()} ${e.localizedMessage.orEmpty()}" }
        catch (_: LinkageError) { "设备无法加载识别运行库" }
        finally {
            try { recognizer?.close() } finally { metrics?.record(if (cancelled.get()) "interrupted" else "end") }
        }
        main.post {
            if (executing[id] === cancelled) {
                executing.remove(id)
                val retry = !cancelled.get() && memoryPressure && (executing.isNotEmpty() || AsrLanes.offlineCapacity < 2)
                jobFinished(params, retry)
                if (retry) {
                    record(this, statusScope, message.orEmpty(), choice)
                } else if (!cancelled.get()) {
                    if (message != null) record(this, statusScope, message, choice)
                    TranscriptionQueue.remove(this, id)
                } else TranscriptionQueue.reconcile(this)
                notifyChange(null)
            }
        }
    }

    private fun restoreContext(prior: dev.koememo.phone.sessions.domain.SessionClip, choice: AsrChoice,
                               enhanced: Boolean, cancelled: AtomicBoolean): AcousticContext? {
        return try {
            val previous = LocalTranscription(this, prior, choice).snapshot()
            if (!previous.optBoolean("complete") || previous.optBoolean(PhoneExperiments.DISTANT_SPEECH) != enhanced) return null
            savedContext(prior, previous, enhanced, cancelled::get)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            android.util.Log.w("KoeMemoASR", "Previous clip context unavailable: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun load(choice: AsrChoice, cancelled: AtomicBoolean): PhoneRecognizer = synchronized(modelLoad) {
        if (cancelled.get()) throw CancellationException()
        try { openRecognizer(this, choice, cancelled::get) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw ModelOpenFailure(e) }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val id = params.extras.getString("id") ?: return false
        executing.remove(id)?.set(true)
        val scope = params.extras.getString(SCOPE) ?: return false
        val retry = TranscriptionQueue.plan(this, TranscriptionQueue.tasks(this)).any { it.token == id }
        if (retry) record(this, transcriptionScope(scope, params.extras.getString("watch_run")), "系统暂缓，等待继续", AsrChoice.from(params.extras.getString("engine")))
        notifyChange(null)
        return retry
    }

    companion object {
        private val executing = mutableMapOf<String, AtomicBoolean>()
        private val modelLoad = Any()
        private val clipLocks = Array(64) { Any() }
        internal fun yieldTask(token: String?) { executing[token]?.set(true) }
        internal fun running(token: String) = executing[token]?.get() == false
        private const val SCOPE = "scope"
        private val executor = Executors.newFixedThreadPool(2)
        internal val listeners = mutableSetOf<(File?) -> Unit>()
        internal fun notifyChange(file: File?) = listeners.toList().forEach { it(file) }
        private fun prefs(context: Context) = context.getSharedPreferences("transcription-job", Context.MODE_PRIVATE)
        fun chargingOnly(context: Context) = prefs(context).getBoolean("charging_only", false)
        fun setChargingOnly(context: Context, value: Boolean) =
            prefs(context).edit().putBoolean("charging_only", value).apply()
        fun active(context: Context): String? = TranscriptionQueue.tasks(context).firstOrNull()?.path
        internal fun choice(context: Context, target: File, watchRun: String? = null): AsrChoice? =
            TranscriptionQueue.tasks(context).firstOrNull { it.covers(target.canonicalPath, watchRun) }?.let { AsrChoice.known(it.engine) }
        private fun messageKey(scope: String, choice: AsrChoice) =
            if (choice == AsrChoice.legacy) "message:$scope" else "message:${choice.key}:$scope"
        internal fun status(context: Context, scope: String, choice: AsrChoice) =
            prefs(context).getString(messageKey(scope, choice), "").orEmpty().let {
                if (it == "queued_charging") context.getString(R.string.batch_charge_queued) else it
            }
        private fun record(context: Context, scope: String, message: String, choice: AsrChoice) {
            prefs(context).edit().putString(messageKey(scope, choice), message).apply()
        }

        internal fun start(context: Context, target: File, choice: AsrChoice = AsrChoice.legacy, watchRun: String? = null) {
            TranscriptionQueue.enqueue(context, listOf(target), choice, priority = true, watchRun = watchRun)
        }

        fun pause(context: Context, target: File) {
            val task = TranscriptionQueue.tasks(context).firstOrNull { it.covers(target.canonicalPath) } ?: return
            record(context, task.path, "已暂停，可继续转写", AsrChoice.from(task.engine))
            TranscriptionQueue.remove(context, task.token)
        }
    }
}
