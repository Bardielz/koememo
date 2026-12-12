package dev.koememo.phone.transcription.presentation

import android.content.Context
import dev.koememo.phone.R
import dev.koememo.phone.presentation.TaskMark
import dev.koememo.phone.transcription.infrastructure.offline.OfflineTranscriptionJob
import dev.koememo.phone.transcription.infrastructure.offline.TranscriptionTask
import io.github.bardielz.fieldsignalkit.runtime.TaskState

internal data class TranscriptionLabel(val text: String, val mark: TaskMark?)

/** Different engines can have jobs for one recording. A live job owns its row first. */
internal fun Context.transcriptionLabels(tasks: List<TranscriptionTask>): Map<String, TranscriptionLabel> =
    tasks.groupBy { it.statusScope }.mapValues { (_, jobs) ->
        val task = jobs.firstOrNull { it.pending && OfflineTranscriptionJob.running(it.token) }
            ?: jobs.firstOrNull { it.pending } ?: jobs.last()
        transcriptionLabel(task)
    }

internal fun Context.transcriptionLabel(task: TranscriptionTask): TranscriptionLabel = when (task.state) {
    TaskState.WAIT_AUDIO -> TranscriptionLabel(getString(R.string.task_wait_audio), TaskMark.PAUSED)
    TaskState.WAIT_MODEL -> TranscriptionLabel(getString(R.string.task_wait_model), TaskMark.PAUSED)
    TaskState.PAUSED -> TranscriptionLabel(getString(R.string.task_paused), TaskMark.PAUSED)
    TaskState.FAILED -> TranscriptionLabel(getString(R.string.task_failed), TaskMark.INTERRUPTED)
    TaskState.COMPLETE -> TranscriptionLabel(getString(R.string.task_completed), TaskMark.COMPLETE)
    TaskState.QUEUED -> {
        val position = OfflineTranscriptionJob.position(task.token)
        when {
            !OfflineTranscriptionJob.running(task.token) -> TranscriptionLabel(getString(R.string.batch_waiting), null)
            position == null -> TranscriptionLabel(getString(R.string.batch_running), TaskMark.PREPARING)
            else -> TranscriptionLabel(getString(R.string.task_transcribing, position.first, position.second), TaskMark.TRANSCRIBING)
        }
    }
}
