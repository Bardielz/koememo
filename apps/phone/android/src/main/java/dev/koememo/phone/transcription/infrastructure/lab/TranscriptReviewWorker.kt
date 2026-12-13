package dev.koememo.phone.transcription.infrastructure.lab

import dev.koememo.phone.sessions.infrastructure.scopedKey
import dev.koememo.phone.sessions.infrastructure.requireRun
import dev.koememo.phone.transcription.application.InferenceCoordinator
import io.github.bardielz.fieldsignalkit.runtime.Workload
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.icu.text.Transliterator
import androidx.work.*
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.transcription.domain.AutomaticCorrection
import dev.koememo.phone.transcription.domain.SessionTerm
import dev.koememo.phone.transcription.domain.SessionTermMatcher
import dev.koememo.phone.transcription.domain.overlaps
import dev.koememo.phone.transcription.domain.reviewPrompts
import dev.koememo.phone.transcription.domain.TranscriptReview
import dev.koememo.phone.transcription.infrastructure.InferenceMetrics
import dev.koememo.phone.transcription.infrastructure.offline.*
import dev.koememo.phone.transcription.infrastructure.transcriptLines
import dev.koememo.phone.speakers.infrastructure.*
import java.io.File

class TranscriptReviewWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    @Volatile private var active: TextEngine? = null
    override fun onStopped() { active?.close() }

    override fun doWork(): Result {
        val context = applicationContext
        val target = File(requireNotNull(inputData.getString("target"))).canonicalFile
        val directory = if (target.isDirectory) target else requireNotNull(target.parentFile)
        val choice = AsrChoice.known(inputData.getString("engine")) ?: return Result.failure()
        val run = inputData.getString("run")
        val contextual = inputData.getBoolean("context", true)
        val auto = contextual && inputData.getBoolean("automatic", false)
        val metrics = if (PhoneExperiments.inferenceMetrics(context))
            InferenceMetrics(context, "gemma-e2b-review-" + if (contextual) "context" else "single", id.toString()) else null
        if (!InferenceCoordinator.tryAcquire(Workload.REVIEW)) return Result.retry()
        metrics?.record("start")
        var deferred = false
        return try {
            val speakers = SpeakerStore(context, directory, SessionSpeakers(context, directory, run).method(), run)
            val analysis = speakers.analysis()
            val names = speakers.names()
            val lines = loadAudioSession(directory, target.takeUnless { it.isDirectory }, directory.requireRun(run)).clips.filterNot { it.hashMismatch }.flatMap { clip ->
                val store = LocalTranscription(context, clip, choice)
                transcriptLines(context, clip, choice, analysis, names, store.snapshot())
            }
            if (lines.isEmpty()) return Result.failure(workDataOf("error" to context.getString(dev.koememo.phone.R.string.review_requires_text)))
            val glossary = context.getSharedPreferences("confirmed-transcript-terms", Context.MODE_PRIVATE)
            val romanize = Transliterator.getInstance("Han-Latin")
            val terms = glossary.getStringSet(scopedKey(directory.path, run), emptySet()).orEmpty().sorted()
            val spellings = terms.mapNotNull { SessionTerm.parse(it)?.spelling }.distinct()
            val matcher = if (auto) SessionTermMatcher(terms, romanize::transliterate) else null
            val glossaryKey = if (auto) stableDigest(terms.joinToString("\u0000")) else ""
            // Commit known terms before model inference so a slow or unavailable model cannot lose them.
            val termChanges = lines.map { line ->
                if (isStopped) return Result.failure()
                val matches = if (line.edit == null) matcher?.changes(line.original).orEmpty() else emptyList()
                val fresh = matches.filterNot { match -> line.changes.any { old ->
                    old == match || ((old.accepted || old.dismissed) && old.overlaps(match))
                } }
                if (fresh.isNotEmpty()) {
                    val pending = line.changes.filter { !it.accepted && !it.dismissed && fresh.none(it::overlaps) }
                    LocalTranscription(context, line.clip, choice).propose(line.start, line.end, line.original,
                        "terms/$glossaryKey", pending + fresh)
                }
                matches
            }
            if (auto && !TranscriptModel.BASE.installed(context)) return Result.success(workDataOf("termsOnly" to true))
            val deadline = SystemClock.elapsedRealtime() + 8 * 60_000
            val worker = TextEngine(context, TranscriptModel.BASE, Workload.REVIEW) { isStopped }.also { active = it }
            for ((i, line) in lines.withIndex()) {
                if (isStopped) return Result.failure()
                if (InferenceCoordinator.liveWaiting || SystemClock.elapsedRealtime() >= deadline) {
                    deferred = true
                    return Result.retry()
                }
                if (line.edit != null) continue
                val prompts = reviewPrompts(line.original,
                    lines.subList(maxOf(0, i - 3), i).map { it.confirmedText },
                    lines.subList(i + 1, minOf(i + 4, lines.size)).map { it.confirmedText }, spellings.take(64),
                    if (contextual) romanize::transliterate else null)
                val nearby = lines.subList(maxOf(0, i - 3), minOf(i + 4, lines.size))
                    .filter { it !== line }.joinToString(" ") { it.confirmedText.take(80) }
                val contextText = listOf(nearby, spellings.take(16).joinToString("、").take(160)).filter { it.isNotBlank() }.joinToString("\n")
                val key = stableDigest("review-v4/$auto/$glossaryKey/" + TranscriptModel.BASE.sha + prompts.joinToString { it.prompt } + contextText)
                val store = LocalTranscription(context, line.clip, choice)
                if (!store.reviewed(line.start, key)) {
                    val suggestions = prompts.flatMap { part ->
                        if (isStopped) return Result.failure()
                        val pairs = if (auto) {
                            fun generate(second: Boolean) = AutomaticCorrection.candidate(part.target,
                                worker.run(AutomaticCorrection.prompt(part.target, contextText, second)).decodeToString())
                            val proposed = generate(false)
                            if (proposed == null) emptyList() else {
                                if (isStopped) return Result.failure()
                                val confirmed = contextText.isNotBlank() &&
                                    AutomaticCorrection.confirm(proposed, generate(true), romanize::transliterate)
                                listOf(proposed.copy(accepted = confirmed, automatic = confirmed))
                            }
                        } else TranscriptReview.parse(part.target, worker.run(part.prompt).decodeToString())
                        pairs.map { it.copy(offset = part.offset + it.offset) }
                    }
                    if (isStopped) return Result.failure()
                    val matched = termChanges[i]
                    val merged = matched + suggestions.filterNot { model -> matched.any { it.overlaps(model) } }
                    store.propose(line.start, line.end, line.original, key, merged.sortedBy { it.offset })
                }
                setProgressAsync(workDataOf("done" to i + 1, "total" to lines.size)).get()
            }
            Result.success()
        } catch (e: Exception) {
            Result.failure(workDataOf("error" to (e.localizedMessage ?: e.javaClass.simpleName).take(256)))
        } finally {
            active?.close()
            active = null
            InferenceCoordinator.release(Workload.REVIEW)
            metrics?.record("end")
            // Also summarize the available text on terminal review failure. Keep the previous
            // digest so a review without accepted changes can skip the entire model call.
            if (auto && !isStopped && !deferred) RecordingOverviewWorker.enqueue(context, target, choice, run)
        }
    }
    companion object {
        internal fun name(target: File, choice: AsrChoice, run: String? = null) = "text-review/" + stableDigest(scopedKey(target.path, run) + "/" + choice.family.modelId)
        internal fun afterTranscription(context: Context, target: File, choice: AsrChoice, run: String? = null) {
            if (!PhoneExperiments.enabled(context) || !enabled(context)) {
                RecordingOverviewWorker.enqueue(context, target, choice, run)
                return
            }
            val session = if (target.isDirectory) target else target.parentFile ?: return
            val hasTerms = context.getSharedPreferences("confirmed-transcript-terms", Context.MODE_PRIVATE)
                .getStringSet(scopedKey(session.canonicalPath, run), emptySet()).orEmpty().isNotEmpty()
            if (hasTerms || TranscriptModel.BASE.installed(context))
                start(context, target, choice, contextual = true, automatic = true,
                    policy = ExistingWorkPolicy.APPEND_OR_REPLACE, run = run)
            else RecordingOverviewWorker.enqueue(context, target, choice, run)
        }
        internal fun enabled(context: Context) = PhoneExperiments.prefs(context).getBoolean("auto_review", true)
        internal fun start(context: Context, target: File, choice: AsrChoice, contextual: Boolean, automatic: Boolean = false,
                           policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP, run: String? = null) {
            val job = OneTimeWorkRequestBuilder<TranscriptReviewWorker>().setInputData(workDataOf(
                "target" to target.path, "run" to run, "engine" to choice.key, "context" to contextual, "automatic" to automatic)).build()
            WorkManager.getInstance(context).enqueueUniqueWork(name(target, choice, run), policy, job)
        }
    }
}
