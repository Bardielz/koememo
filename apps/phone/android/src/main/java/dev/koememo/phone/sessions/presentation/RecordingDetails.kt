package dev.koememo.phone.sessions.presentation

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.TranscriptionActivity
import dev.koememo.phone.R
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.sessions.infrastructure.alignedSources
import dev.koememo.phone.sessions.infrastructure.directoryTimeline
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.sync.ContextWindow
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.sync.MarkPosition
import dev.koememo.sync.PlaybackSpan
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executor

internal fun Context.recordingReaderIntent(directory: File) =
    Intent(this, TranscriptionActivity::class.java).putExtra("path", directory.path)
        .putExtra("recordingDetail", true)

internal fun AppCompatActivity.showRecordingAlignment(player: RecordingPlayer, io: Executor, message: (String) -> Unit) {
    val current = player.currentFile ?: return message(getString(R.string.audio_unavailable))
    val offset = player.currentOffset
    player.pauseForNavigation()
    io.execute {
        val result = runCatching { alignedSources(File(filesDir, "audio"), current, offset) }
        runOnUiThread {
            if (isDestroyed || isFinishing) return@runOnUiThread
            val data = result.getOrElse { message(it.localizedMessage ?: getString(R.string.read_timeline_error)); return@runOnUiThread }
            if (data.matches.isEmpty()) { message(getString(R.string.no_overlap)); return@runOnUiThread }
            val clock = DateFormat.getTimeInstance(DateFormat.MEDIUM)
            val labels = data.matches.map { hit ->
                val kind = if (hit.wallMs == data.currentMs) getString(R.string.overlap_here) else getString(R.string.overlap_later)
                getString(R.string.at_source, sourceName(hit.file.parentFile!!), clock.format(Date(hit.wallMs)), kind)
            }
            MaterialAlertDialogBuilder(this).setTitle(getString(R.string.select_overlap))
                .setItems(labels.toTypedArray()) { _, index ->
                    val hit = data.matches[index]
                    startActivity(recordingReaderIntent(hit.file.parentFile!!)
                        .putExtra("alignedFile", hit.file.name).putExtra("alignedHash", hit.hash).putExtra("alignedMs", hit.offsetMs))
                }.setNegativeButton(getString(R.string.close), null).show()
        }
    }
}

internal fun AppCompatActivity.showRecordingDetails(dir: File, io: Executor) {
    io.execute {
        val result = runCatching { describeSession(dir, loadAudioSession(dir)) }
        runOnUiThread {
            if (!isDestroyed && !isFinishing) MaterialAlertDialogBuilder(this).setTitle(getString(R.string.recording_details))
                .setMessage(result.getOrElse { "无法读取录制详情" }).setPositiveButton(getString(R.string.close), null).show()
        }
    }
}
private data class ContextItem(val span: PlaybackSpan, val window: ContextWindow, val time: Long?)

internal fun AppCompatActivity.showRecordingContext(dir: File, clips: List<SessionClip>, message: (String) -> Unit, playVerified: (File, Int, String) -> Unit) {
    Thread {
        val result = runCatching {
            clips.filterNot { it.hashMismatch }.flatMap { clip ->
                val span = clip.span ?: return@flatMap emptyList()
                span.windows.values.map { window ->
                    ContextItem(span, window, clip.run?.timeAt(span.file, window.startMs.toLong()))
                }
            }
        }
        runOnUiThread {
            if (isDestroyed || isFinishing) return@runOnUiThread
            val items = result.getOrElse { message(getString(R.string.health_watch_error)); return@runOnUiThread }
            if (items.isEmpty()) message(getString(R.string.no_motion_samples))
            else contextDialog(dir, items, false, playVerified)
        }
    }.start()
}

private fun AppCompatActivity.contextDialog(dir: File, items: List<ContextItem>, byMotion: Boolean, playVerified: (File, Int, String) -> Unit) {
    val sorted = if (byMotion) items.sortedByDescending { it.window.meanMotion } else items
    val clock = DateFormat.getTimeInstance(DateFormat.MEDIUM)
    val adapter = object : ArrayAdapter<ContextItem>(this, android.R.layout.simple_list_item_1, sorted) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val label = super.getView(position, convertView, parent) as TextView
            val item = sorted[position]
            val t = item.time?.let { clock.format(java.util.Date(it)) } ?: item.span.file
            val sec = item.window.startMs / 1000
            label.isSingleLine = false
            label.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
            label.text = "%s　%d:%02d\n%s".format(t, sec / 60, sec % 60, item.window.description(this@contextDialog))
            return label
        }
    }
    MaterialAlertDialogBuilder(this).setTitle(if (byMotion) R.string.health_by_motion else R.string.health_by_time)
        .setAdapter(adapter) { _, i ->
            val item = sorted[i]
            playVerified(File(dir, item.span.file), item.window.startMs, item.span.hash)
        }.setNeutralButton(if (byMotion) R.string.health_sort_time else R.string.health_sort_motion) { _, _ -> contextDialog(dir, items, !byMotion, playVerified) }
        .setNegativeButton(getString(R.string.close), null).show()
}

internal fun AppCompatActivity.showRecordingMarks(dir: File, message: (String) -> Unit, playVerified: (File, Int, String) -> Unit) {
    Thread {
        val result = runCatching { directoryTimeline(dir) }
        runOnUiThread {
            if (isDestroyed || isFinishing) return@runOnUiThread
            val runs = result.getOrElse {
                message("无法读取本次录音的时间轴")
                return@runOnUiThread
            }
            val marks = runs.flatMap { run -> run.marks.map { mark -> mark to run.locate(mark) } }
            if (marks.isEmpty()) {
                message(if (runs.isEmpty()) "这次录音尚无可用时间轴" else "本次录音没有标记")
                return@runOnUiThread
            }
            val clock = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
            val spans = runs.flatMap { it.spans }.associateBy { it.file }
            val items = marks.map { (mark, position) ->
                val where = when (position) {
                    is MarkPosition.Audio -> listOfNotNull("回听", spans[position.file]?.contextAt(position.offsetMs)?.description(this)).joinToString("\n")
                    MarkPosition.Omitted -> "此处静音已省略"
                    MarkPosition.Unknown -> "原音位置未知"
                }
                clock.format(java.util.Date(mark.wallMs)) + "　" + where
            }
            MaterialAlertDialogBuilder(this).setTitle("本次录音的标记")
                .setItems(items.toTypedArray()) { _, i ->
                    val position = marks[i].second as? MarkPosition.Audio ?: return@setItems
                    val audio = File(dir, position.file)
                    spans[position.file]?.takeIf { it.hash == position.hash }?.let { playVerified(audio, position.offsetMs, it.hash) }
                }.show()
        }
    }.start()
}
