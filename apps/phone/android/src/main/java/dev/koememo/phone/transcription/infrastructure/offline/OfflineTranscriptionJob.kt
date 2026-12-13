package dev.koememo.phone.transcription.infrastructure.offline

import io.github.bardielz.fieldsignalkit.runtime.TaskState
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
    private class MissingAudio : Exception()
    private class ModelOpenFailure(cause: Exception) : Exception(cause.localizedMessage, cause)
    private val main = Handler(Looper.getMainLooper())


    override fun onStartJob(params: JobParameters): Boolean {
        val scope = params.extras.getString(SCOPE) ?: return false
        val choice = AsrChoice.known(params.extras.getString("engine")) ?: return false
        val id = params.extras.getString("id") ?: return false
        TranscriptionQueue.reconcile(this)
        if (TranscriptionQueue.plan(this, TranscriptionQueue.tasks(this)).none { it.token == id }) return false
        val cancelled = AtomicBoolean()
        positions.remove(id)
        executing.put(id, cancelled)?.set(true)
        notifyChange(null)
        executor.execute { AsrLanes.offline { transcribe(params, id, scope, choice, cancelled) } }
        return true
    }

    private fun transcribe(params: JobParameters, id: String, scope: String, choice: AsrChoice, cancelled: AtomicBoolean) {

        var recognizer: PhoneRecognizer? = null
        var current: File? = null
        var memoryPressure = false
        var state = TaskState.FAILED
        val metrics = if (PhoneExperiments.inferenceMetrics(this))
            InferenceMetrics(this, choice.key, java.util.UUID.randomUUID().toString()) else null
        metrics?.record("start")
        val watchRun = params.extras.getString("watch_run")
        val statusScope = transcriptionScope(scope, watchRun)
        val ledger = TaskLedger(filesDir, statusScope, choice.family.modelId, id)
        val sourceDir = File(scope).let { if (it.isDirectory) it.path else requireNotNull(it.parent) }
        val audioVersion = TranscriptionQueue.audioVersion(sourceDir)
        fun publish(message: String?, file: File? = null, position: Pair<Int, Int>? = null) {
            main.post {
                if (executing[id] === cancelled && !cancelled.get()) {
                    if (position != null) positions[id] = position
                    if (message != null) record(this, statusScope, message, choice)
                    notifyChange(file)
                }
            }
        }
        var invalidated = false
        var parallelSpeakers = false
        var message = try {
            if (cancelled.get()) throw CancellationException()
            val target = File(scope)
            val directory = if (target.isDirectory) target else requireNotNull(target.parentFile)
            val run = watchRun?.let { id ->
                WatchRecordingIndex().runs(directory).find { it.id == id } ?: throw MissingAudio()
            }
            val session = loadAudioSession(directory, target.takeUnless { it == directory }, run)
            val clips = session.clips
            ledger.expected += when {
                run != null -> run.files
                target != directory -> setOf(target.name)
                else -> session.catalog?.hashes?.keys.orEmpty() + session.runs.flatMap { r -> r.spans.map { it.file } }
            }
            ledger.expected += clips.map { it.file.name }
            ledger.sealed = run == null || run.endMs != null || run.interrupted || session.runs.singleOrNull()?.captureUs != null
            if (clips.isEmpty()) throw MissingAudio()
            ledger.save(TaskState.QUEUED, null)
            // Speakers need verified audio, not text. Both jobs still acquire the shared inference budget.
            parallelSpeakers = target.isDirectory && ledger.sealed && clips.none { it.hashMismatch } &&
                clips.mapTo(hashSetOf()) { it.file.name }.containsAll(ledger.expected) && runCatching {
                    val speakers = dev.koememo.phone.speakers.infrastructure.SessionSpeakers(this, directory, watchRun)
                    if (speakers.automatic && speakers.method().directory(this).isDirectory) {
                        speakers.start(sharePcm = true)
                        true
                    } else false
                }.getOrDefault(false)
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
                            publish("正在转写 ${index + 1}/${clips.size} · ${clip.file.name}", position = (index + 1) to clips.size)
                            val engine = recognizer ?: load(choice, cancelled, metrics).also { recognizer = it }
                            val prior = clips.getOrNull(index - 1)
                            val context = if (prior != null && contiguousFiles(prior, clip) && data.getJSONArray("windows").length() == 0) {
                                inherited ?: restoreContext(prior, choice, PhoneExperiments.distantSpeech(this), cancelled)
                            } else null
                            previousContext = transcript.run(data, engine, cancelled::get, context, share = parallelSpeakers) {
                                if (!invalidated) {
                                    dev.koememo.phone.sessions.infrastructure.RecordingNames(this).invalidate(directory, watchRun)
                                    invalidated = true
                                }
                                rememberVersion()
                                publish(null, clip.file)
                            }
                        }
                        ledger.confirm(clip.file.name, clip.hash, data)
                        if (index % 8 == 7) ledger.save(TaskState.QUEUED, null)
                        rememberVersion()
                    } catch (e: CancellationException) { throw e }
                    catch (e: ModelOpenFailure) { throw e }
                    catch (e: Exception) { ledger.failed.add(clip.file.name); failures.add("${clip.file.name} · ${e.localizedMessage}") }
                }
                publish(null, clip.file)
            }
            state = ledger.coverage.state()
            when (state) {
                TaskState.COMPLETE -> getString(if (run?.interrupted == true) R.string.run_transcription_recovered
                    else R.string.run_transcription_complete)
                TaskState.WAIT_AUDIO -> getString(R.string.run_wait_remaining)
                else -> "完成 ${ledger.confirmed.size}/${ledger.expected.size} 段，首个失败片段：${failures.firstOrNull().orEmpty()}"
            }
        } catch (_: MissingAudio) {
            state = TaskState.WAIT_AUDIO
            getString(R.string.run_wait_remaining)
        } catch (_: CancellationException) { null }
        catch (e: ModelOpenFailure) {
            if (!choice.family.installed(this)) state = TaskState.WAIT_MODEL
            memoryPressure = e.cause is io.github.bardielz.fieldsignalkit.android.inference.InsufficientModelMemory
            e.localizedMessage ?: "模型启动失败"
        }
        catch (e: Exception) { "转写中断 · ${current?.name.orEmpty()} ${e.localizedMessage.orEmpty()}" }
        catch (_: LinkageError) { "设备无法加载识别运行库" }
        finally {
            runCatching { recognizer?.close() }.onFailure { android.util.Log.w("KoeMemoASR", "Close failed", it) }
            metrics?.record(if (cancelled.get()) "interrupted" else "end")
        }
        if (!cancelled.get()) {
            try {
                ledger.save(state, message)
                if (state == TaskState.COMPLETE && !cancelled.get()) {
                    val target = File(scope)
                    val directory = if (target.isDirectory) target else requireNotNull(target.parentFile)
                    val speakers = dev.koememo.phone.speakers.infrastructure.SessionSpeakers(this, directory, watchRun)
                    if (!parallelSpeakers && target.isDirectory && speakers.automatic && speakers.method().directory(this).isDirectory) speakers.start()
                    dev.koememo.phone.transcription.infrastructure.lab.TranscriptReviewWorker.afterTranscription(this, target, choice, watchRun)
                }
            } catch (e: Exception) {
                if (state != TaskState.COMPLETE) state = TaskState.FAILED
                message = e.localizedMessage ?: e.javaClass.simpleName
            }
        }
        main.post {
            if (executing[id] === cancelled) {
                executing.remove(id)
                positions.remove(id)
                val retries = TranscriptionQueue.tasks(this).find { it.token == id }?.retries ?: 0
                val retry = !cancelled.get() && memoryPressure && retries < 3
                jobFinished(params, retry)
                if (retry) {
                    record(this, statusScope, message.orEmpty(), choice)
                    TranscriptionQueue.retry(this, id, retries + 1)
                } else if (!cancelled.get()) {
                    message?.let { record(this, statusScope, it, choice) }
                    if ((state == TaskState.WAIT_AUDIO || state == TaskState.COMPLETE && watchRun != null) &&
                        audioVersion != TranscriptionQueue.audioVersion(sourceDir) ||
                        state == TaskState.WAIT_MODEL && choice.family.installed(this)) state = TaskState.QUEUED
                    TranscriptionQueue.finish(this, id, state)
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

    private fun load(choice: AsrChoice, cancelled: AtomicBoolean, metrics: InferenceMetrics?): PhoneRecognizer = synchronized(modelLoad) {
        if (cancelled.get()) throw CancellationException()
        try { openRecognizer(this, choice, metrics, cancelled::get) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw ModelOpenFailure(e) }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val id = params.extras.getString("id") ?: return false
        executing.remove(id)?.set(true)
        positions.remove(id)
        val scope = params.extras.getString(SCOPE) ?: return false
        val retry = TranscriptionQueue.plan(this, TranscriptionQueue.tasks(this)).any { it.token == id }
        if (retry) record(this, transcriptionScope(scope, params.extras.getString("watch_run")), "系统暂缓，等待继续", AsrChoice.from(params.extras.getString("engine")))
        notifyChange(null)
        return retry
    }

    companion object {
        // Main thread only, keyed by the same token as the running job.
        private val positions = mutableMapOf<String, Pair<Int, Int>>()
        internal fun position(token: String) = positions[token]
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
