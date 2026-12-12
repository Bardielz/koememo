package dev.koememo.phone.transcription.infrastructure.lab

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.koememo.phone.R
import dev.koememo.phone.bootstrap.PhoneInference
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
import dev.koememo.phone.transcription.application.withPortableFallback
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit

/** Serialise large Gemma text workers on the phone; recordings and their manual names stay independent. */
internal val gemmaTextBusy = AtomicBoolean()

class RecordingOverviewWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    @Volatile private var active: TranscriptWorker? = null
    override fun onStopped() { active?.close() }

    override fun doWork(): Result {
        val context = applicationContext
        if (!available(context)) return Result.failure(workDataOf("error" to context.getString(R.string.overview_needs_model)))
        if (PhoneCaptureService.running || !gemmaTextBusy.compareAndSet(false, true)) return Result.retry()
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
                    if (target == dir) runs else listOf(runs.find { target.name in it.files })
                else -> listOf(null)
            }
            val storage = RecordingNames(context)
            val model = TranscriptModel.BASE
            val useNpu = context.getSharedPreferences("transcript-inference", Context.MODE_PRIVATE).getBoolean("prefer_htp", true)
            val preferred = if (useNpu && PhoneInference.capabilities(context).offers(TranscriptBackend.HTP.capability(model)))
                TranscriptBackend.HTP else TranscriptBackend.CPU
            val archive = if (scopes.size > 1) loadAudioSession(dir) else null
            val speakers = SpeakerStore(context, dir, SessionSpeakers(context, dir).method())
            val speakerData = speakers.analysis()
            val speakerNames = speakers.names()
            var hasText = false
            var selectedBackend = preferred
            for (run in scopes) {
                if (isStopped) return Result.retry()
                val session = if (archive == null || run == null) loadAudioSession(dir, run = run) else
                    AudioSession(archive.runs.filter { it.wallMs == run.wallMs }, archive.clips.filter { it.file.name in run.files },
                        archive.timelineError, null)
                val paragraphs = wording(dir, session, choice, speakerData, speakerNames)
                val excerpt = overviewExcerpt(paragraphs)
                if (excerpt.text.isBlank()) continue
                hasText = true
                val digest = stableDigest("overview-v1/${model.sha}/${choice.key}/${excerpt.sampled}/${excerpt.text}")
                if (storage.overview(dir, run?.id)?.sourceDigest == digest) continue
                val value = withPortableFallback(selectedBackend, TranscriptBackend.CPU, { !isStopped }, {
                    Log.i("KoeMemoGemma", "overview retry on CPU")
                    active?.close()
                    active = null
                    selectedBackend = TranscriptBackend.CPU
                }) { backend ->
                    val worker = active ?: TranscriptWorker(context, model, backend).also { active = it }
                    parseOverview(worker.run(overviewPrompt(excerpt)).decodeToString(), excerpt)
                }
                if (isStopped) return Result.retry()
                if (value != null) storage.saveOverview(dir, run?.id, SavedOverview(value, excerpt.sampled, digest))
                else if (!inputData.getBoolean("automatic", false)) return Result.failure(workDataOf("error" to context.getString(R.string.overview_insufficient)))
            }
            if (hasText) Result.success() else Result.failure(workDataOf("error" to context.getString(R.string.overview_needs_text)))
        } catch (e: Exception) {
            Result.failure(workDataOf("error" to (e.localizedMessage ?: e.javaClass.simpleName).take(240)))
        } finally {
            active?.close()
            active = null
            gemmaTextBusy.set(false)
        }
    }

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
        internal fun available(context: Context) = PhoneExperiments.enabled(context) && TranscriptModel.BASE.file(context).isFile
        internal fun workName(dir: File) = "recording-overview/" + stableDigest(dir.canonicalPath)
        internal fun enqueue(context: Context, target: File, choice: AsrChoice, run: String? = null,
                             automatic: Boolean = true, afterEdit: Boolean = false): java.util.UUID? {
            if (!available(context)) return null
            val dir = if (target.isDirectory) target else target.parentFile ?: return null
            val job = OneTimeWorkRequestBuilder<RecordingOverviewWorker>()
                .setInputData(workDataOf("target" to target.path, "engine" to choice.key, "run" to run, "automatic" to automatic))
            if (automatic) job.setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            if (afterEdit) job.setInitialDelay(8, TimeUnit.SECONDS)
            val request = job.build()
            val name = if (afterEdit) "overview-edit/" + stableDigest(target.canonicalPath + "/" + choice.key) else workName(dir)
            val policy = if (afterEdit) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE
            WorkManager.getInstance(context).enqueueUniqueWork(name, policy, request)
            return request.id
        }
    }
}
