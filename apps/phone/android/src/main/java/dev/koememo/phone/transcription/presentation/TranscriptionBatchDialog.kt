package dev.koememo.phone.transcription.presentation

import android.content.Context
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R
import dev.koememo.phone.transcription.infrastructure.offline.*
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.sessions.presentation.sessionTitle
import java.io.File

internal fun AppCompatActivity.pickTranscriptionBatch(recordings: List<File>) {
    val choice = AsrChoice.from(getSharedPreferences("asr-model", Context.MODE_PRIVATE).getString("selected", null))
    if (recordings.isEmpty() || !choice.family.directory(this).isDirectory) {
        val tip = if (recordings.isEmpty()) getString(R.string.batch_no_recordings)
            else getString(R.string.batch_needs_model, choice.family.label)
        Toast.makeText(this, tip, Toast.LENGTH_LONG).show()
        return
    }
    val checked = BooleanArray(recordings.size)
    val names = RecordingNames(this)
    val labels = recordings.map { names.get(it) ?: sessionTitle(it, resources.configuration.locales[0]) }.toTypedArray()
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
        val selected = recordings.filterIndexed { i, _ -> checked[i] }
        if (selected.isEmpty()) return@setOnClickListener
        runCatching { TranscriptionQueue.enqueue(this, selected, choice, priority = false) }.onSuccess {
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
            OfflineTranscriptionJob.running(task.token) -> R.string.batch_running
            task in planned && task.charging -> R.string.batch_wait_charger
            task in planned -> R.string.batch_scheduled
            else -> R.string.batch_waiting
        }
        "${getString(state)} · $title\n${AsrChoice.from(task.engine).label}"
    }.toTypedArray()
    MaterialAlertDialogBuilder(this).setTitle(R.string.batch_queue).setItems(labels) { _, i ->
        val task = tasks[i]
        MaterialAlertDialogBuilder(this).setTitle(labels[i])
            .setItems(arrayOf(getString(R.string.batch_prioritize), getString(R.string.batch_remove))) { _, action ->
                if (TranscriptionQueue.tasks(this).none { it.token == task.token }) return@setItems
                if (action == 0) TranscriptionQueue.enqueue(this, listOf(File(task.path)), AsrChoice.from(task.engine), priority = true, watchRun = task.watchRun)
                else TranscriptionQueue.remove(this, task.token)
            }.show()
    }.show()
}
