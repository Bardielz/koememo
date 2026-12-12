package dev.koememo.phone.transcription.presentation

import io.github.bardielz.fieldsignalkit.runtime.TaskState
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R
import dev.koememo.phone.transcription.infrastructure.offline.*
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.sessions.presentation.sessionTitle
import dev.koememo.phone.sessions.presentation.BrowserRow
import java.io.File

internal fun batchRows(shown: List<BrowserRow>) = shown.filter { it.hasAudio && !it.archiveOnly }
    .distinctBy { it.file to it.runId }

internal fun AppCompatActivity.pickTranscriptionBatch(shown: List<BrowserRow>) {
    val recordings = batchRows(shown)
    val choice = defaultAsr()
    if (recordings.isEmpty() || !choice.family.installed(this)) {
        val tip = if (recordings.isEmpty()) getString(R.string.batch_no_recordings)
            else getString(R.string.batch_needs_model, choice.family.label)
        Toast.makeText(this, tip, Toast.LENGTH_LONG).show()
        return
    }
    val checked = BooleanArray(recordings.size)
    val labels = recordings.map { row ->
        row.customName?.let { "$it · ${row.title}" } ?: row.title
    }.toTypedArray()
    val dialog = MaterialAlertDialogBuilder(this).setTitle(getString(R.string.batch_pick_title, choice.label))
        .setMultiChoiceItems(labels, checked) { _, i, selected -> checked[i] = selected }
        .setNegativeButton(android.R.string.cancel, null).setNeutralButton(R.string.batch_select_all, null)
        .setPositiveButton(R.string.batch_enqueue, null).create()
    dialog.show()
    dialog.getButton(-3).setOnClickListener {
        val select = !checked.all { it }
        checked.indices.forEach { checked[it] = select; dialog.listView.setItemChecked(it, select) }
    }
    dialog.getButton(-1).setOnClickListener {
        val selected = recordings.filterIndexed { i, _ -> checked[i] }.map { TranscriptionTarget(it.file, it.runId) }
        if (selected.isEmpty()) return@setOnClickListener
        runCatching { TranscriptionQueue.enqueueTargets(this, selected, choice, priority = false) }.onSuccess {
            Toast.makeText(this, getString(R.string.batch_added, it), Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }.onFailure { Toast.makeText(this, it.localizedMessage, Toast.LENGTH_LONG).show() }
    }
}

internal fun AppCompatActivity.showTranscriptionQueue() {
    val tasks = TranscriptionQueue.tasks(this)
    if (tasks.isEmpty()) {
        Toast.makeText(this, R.string.batch_empty, Toast.LENGTH_SHORT).show()
        return
    }
    val planned = TranscriptionQueue.plan(this, tasks)
    val names = RecordingNames(this)
    val labels = tasks.map { task ->
        val file = File(task.path)
        val title = if (file.isDirectory) names.get(file, task.watchRun) ?: task.watchRun ?: sessionTitle(file, resources.configuration.locales[0]) else file.name
        val state = when {
            task.state == TaskState.WAIT_AUDIO -> R.string.run_wait_remaining
            task.state == TaskState.WAIT_MODEL -> R.string.live_model_missing
            AsrChoice.known(task.engine) == null -> R.string.asr_unsupported
            OfflineTranscriptionJob.running(task.token) -> R.string.batch_running
            task in planned && task.charging -> R.string.batch_wait_charger
            task in planned -> R.string.batch_scheduled
            else -> R.string.batch_waiting
        }
        "${getString(state)} · $title\n${AsrChoice.known(task.engine)?.label ?: task.engine}"
    }.toTypedArray()
    MaterialAlertDialogBuilder(this).setTitle(R.string.batch_queue).setItems(labels) { _, i ->
        val task = tasks[i]
        val engine = AsrChoice.known(task.engine)
        val options = if (engine == null) arrayOf(getString(R.string.batch_remove))
            else arrayOf(getString(R.string.batch_prioritize), getString(R.string.batch_remove))
        MaterialAlertDialogBuilder(this).setTitle(labels[i])
            .setItems(options) { _, action ->
                if (TranscriptionQueue.tasks(this).none { it.token == task.token }) return@setItems
                if (action == 0 && engine != null) TranscriptionQueue.enqueue(this, listOf(File(task.path)), engine, priority = true, watchRun = task.watchRun)
                else TranscriptionQueue.remove(this, task.token)
            }.show()
    }.show()
}
