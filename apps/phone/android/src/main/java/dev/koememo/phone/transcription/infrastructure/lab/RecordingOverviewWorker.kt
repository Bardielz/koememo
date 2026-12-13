package dev.koememo.phone.transcription.infrastructure.lab

import io.github.bardielz.fieldsignalkit.runtime.revisionKey
import dev.koememo.phone.transcription.domain.fullOverview
import dev.koememo.phone.transcription.domain.OverviewExcerpt
import dev.koememo.phone.transcription.infrastructure.offline.readJson
import dev.koememo.phone.transcription.infrastructure.offline.writeJson
import android.util.AtomicFile
import android.os.SystemClock
import org.json.JSONObject
import dev.koememo.phone.transcription.application.InferenceCoordinator
import io.github.bardielz.fieldsignalkit.runtime.Workload
import dev.koememo.phone.sessions.infrastructure.scopedKey
import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.koememo.phone.R
import dev.koememo.phone.recording.infrastructure.PhoneCaptureService
import dev.koememo.phone.sessions.domain.AudioSession
import dev.koememo.phone.sessions.domain.isPhoneSession
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.sessions.infrastructure.SavedOverview
import dev.koememo.phone.sessions.infrastructure.WatchRecordingIndex
import dev.koememo.phone.sessions.infrastructure.WatchRecordingRun
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.speakers.infrastructure.SessionSpeakers
import dev.koememo.phone.speakers.infrastructure.SpeakerStore
import dev.koememo.phone.transcription.domain.ManuscriptRow
import dev.koememo.phone.transcription.domain.manuscriptRows
import dev.koememo.phone.transcription.domain.overviewExcerpt
import dev.koememo.phone.transcription.domain.overviewPrompt
import dev.koememo.phone.transcription.domain.parseOverview
import dev.koememo.phone.transcription.infrastructure.CaptionJournal
import dev.koememo.phone.transcription.infrastructure.manuscriptPage
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.savedCaptions
import java.io.File
import java.util.concurrent.TimeUnit


class RecordingOverviewWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    @Volatile private var active: TextEngine? = null
    override fun onStopped() { active?.close() }

    override fun doWork(): Result {
        val context = applicationContext
        if (!available(context)) return Result.failure(workDataOf("error" to context.getString(R.string.overview_needs_model)))
        if (PhoneCaptureService.running || !InferenceCoordinator.tryAcquire(Workload.SUMMARY)) return Result.retry()
        return try {
            val target = File(requireNotNull(inputData.getString("target"))).canonicalFile
            val dir = if (target.isDirectory) target else requireNotNull(target.parentFile)
            val root = File(context.filesDir, "audio").canonicalFile.toPath()
            require(dir.isDirectory && dir.toPath() != root && dir.toPath().startsWith(root))
            val choice = AsrChoice.known(inputData.getString("engine")) ?: return Result.failure()
            val runs = if (dir.isPhoneSession()) emptyList() else WatchRecordingIndex().runs(dir)
            val selected = inputData.getString("run")
            val scopes: List<WatchRecordingRun?> = when {
                selected != null -> listOf(requireNotNull(runs.find { it.id == selected }))
                inputData.getBoolean("automatic", false) && runs.isNotEmpty() ->
                    if (target == dir) runs else listOf(requireNotNull(runs.find { target.name in it.files }))
                else -> listOf(null)
            }
            val storage = RecordingNames(context)
            val model = TranscriptModel.BASE
            val worker = TextEngine(context, model, Workload.SUMMARY) { isStopped }.also { active = it }
            val archive = if (scopes.size > 1) loadAudioSession(dir) else null
            var hasText = false
            val deadline = SystemClock.elapsedRealtime() + 8 * 60_000
            for (run in scopes) {
                val revision = storage.revision(dir, run?.id)
                if (isStopped) return Result.retry()
                val session = if (archive == null || run == null) loadAudioSession(dir, run = run) else
                    AudioSession(archive.runs.filter { it.wallMs == run.wallMs }, archive.clips.filter { it.file.name in run.files },
                        archive.timelineError, null)
                val speakers = SpeakerStore(context, dir, SessionSpeakers(context, dir, run?.id).method(), run?.id)
                val paragraphs = wording(dir, session, choice, speakers.analysis(), speakers.names())
                val excerpt = overviewExcerpt(paragraphs)
                if (excerpt.text.isBlank()) continue
                hasText = true
                val text = paragraphs.joinToString("\n")
                val source = session.clips.joinToString { revisionKey(it.file.name, it.hash) }
                val key = stableDigest(revisionKey("overview-v2", model.sha, choice.family.modelId, source, text))
                val quick = inputData.getBoolean("automatic", false) && excerpt.sampled
                val digest = if (quick) "sample/$key" else "full/$key"
                val previous = storage.overview(dir, run?.id)?.sourceDigest
                if (previous == digest || previous == "full/$key") continue
                val scope = stableDigest(scopedKey(dir.path, run?.id))
                fun summarize(level: Int, input: OverviewExcerpt): dev.koememo.phone.transcription.domain.RecordingOverview? {
                    val prompt = overviewPrompt(input)
                    val part = stableDigest(revisionKey(model.sha, level.toString(), prompt))
                    val cache = AtomicFile(File(context.cacheDir, "overview-v2/$scope/$part.json"))
                    val cached = readJson(cache, ::JSONObject)
                    return parseOverview(cached.optString("answer"), input) ?: run {
                        val answer = worker.run(prompt).decodeToString()
                        parseOverview(answer, input)?.also {
                            writeJson(cache, JSONObject().put("answer", answer))
                        }
                    }
                }
                val value = if (quick) summarize(-1, excerpt)
                else {
                    if (session.clips.any { it.hashMismatch } || run?.files?.any { name ->
                            session.clips.none { it.file.name == name }
                        } == true) return Result.failure(workDataOf("error" to context.getString(R.string.run_wait_remaining)))
                    fullOverview(text) { level, block ->
                        if (isStopped || InferenceCoordinator.liveWaiting || SystemClock.elapsedRealtime() >= deadline) throw DeferredOverview()
                        summarize(level, OverviewExcerpt(block.text, false))
                    }
                }
                if (isStopped) return Result.retry()
                if (value != null) storage.saveOverview(dir, run?.id, SavedOverview(value, quick, digest), revision)
                else if (!inputData.getBoolean("automatic", false)) return Result.failure(workDataOf("error" to context.getString(R.string.overview_insufficient)))
            }
            if (hasText) Result.success() else Result.failure(workDataOf("error" to context.getString(R.string.overview_needs_text)))
        } catch (_: DeferredOverview) { Result.retry() } catch (e: Exception) {
            Result.failure(workDataOf("error" to (e.localizedMessage ?: e.javaClass.simpleName).take(240)))
        } finally {
            active?.close()
            active = null
            InferenceCoordinator.release(Workload.SUMMARY)
        }
    }

    private class DeferredOverview : Exception()

    private fun wording(dir: File, session: AudioSession, choice: AsrChoice,
                        data: org.json.JSONObject, names: org.json.JSONObject): List<String> {
        val context = applicationContext
        val clock = session.runs.singleOrNull()
        val pages = session.clips.filterNot { it.hashMismatch }.map { clip ->
            context.manuscriptPage(clip, choice, data, names, clock)
        }
        val journal = if (dir.isPhoneSession() && File(dir, CaptionJournal.FILE).isFile) CaptionJournal(dir).read() else emptyList()
        val captions = savedCaptions(dir, session, journal, data, names)
        return manuscriptRows(clock, pages.flatMap { it.lines }, captions, pages.flatMap { it.processed }, pages.flatMap { it.speech })
            .mapNotNull { row -> when (row) {
                is ManuscriptRow.Paragraph -> row.parts.joinToString("") { it.text }
                is ManuscriptRow.Caption -> row.value.let { caption ->
                    caption.edited ?: caption.repair ?: caption.line.text.takeIf { caption.line.kind == "sentence" }
                }
            } }
    }

    companion object {
        internal fun available(context: Context) = PhoneExperiments.enabled(context) && TranscriptModel.BASE.installed(context)
        internal fun workName(dir: File) = "recording-overview/" + stableDigest(dir.canonicalPath)
        internal fun taskTag(dir: File, run: String?) = "overview-status/" + stableDigest(scopedKey(dir.path, run))
        internal fun enqueue(context: Context, target: File, choice: AsrChoice, run: String? = null,
                             automatic: Boolean = true, afterEdit: Boolean = false): java.util.UUID? {
            val dir = if (target.isDirectory) target else target.parentFile ?: return null
            if (afterEdit) RecordingNames(context).invalidate(dir, run)
            if (!available(context)) return null
            val job = OneTimeWorkRequestBuilder<RecordingOverviewWorker>()
                .addTag(taskTag(dir, run))
                .setInputData(workDataOf("target" to target.path, "engine" to choice.key, "run" to run, "automatic" to automatic))
            if (automatic) job.setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            if (afterEdit) job.setInitialDelay(8, TimeUnit.SECONDS)
            val request = job.build()
            val name = if (afterEdit) "overview-edit/" + stableDigest(scopedKey(target.canonicalPath, run) + "/" + choice.family.modelId) else workName(dir)
            val policy = if (afterEdit) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE
            WorkManager.getInstance(context).enqueueUniqueWork(name, policy, request)
            return request.id
        }
    }
}
