package dev.koememo.phone.sessions.presentation

import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.sessions.infrastructure.WatchRecordingIndex
import java.io.File
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.Executor

internal const val ARCHIVE_ORIGIN = "archive_origin_run"
internal const val ARCHIVE_FILE = "archive_origin_file"
internal const val ARCHIVE_OFFSET = "archive_origin_offset"
internal const val ARCHIVE_TIME = "archive_origin_time"

internal fun AppCompatActivity.showWatchDayArchive(directory: File, id: String, io: Executor,
    current: File?, offset: Int, message: (String) -> Unit) {
    val locale = resources.configuration.locales[0]
    val names = RecordingNames(this)
    io.execute {
        val archive = WatchRecordingIndex().archive(directory.parentFile!!)
        val origin = archive.firstOrNull { it.directory == directory && it.run.id == id }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (origin == null) { message(getString(R.string.watch_run_missing)); return@runOnUiThread }
            val sameDay = archive.filter { it.day == origin.day }
            val date = origin.day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
            val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
            val full = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(locale)
            val labels = sameDay.map {
                val start = it.run.startedAt()
                val clock = start.format(if (start.toLocalDate() == origin.day) time else full)
                listOfNotNull(clock, names.get(it.directory, it.run.id)).joinToString(" · ")
            }.toTypedArray()
            val selected = sameDay.indexOf(origin)
            MaterialAlertDialogBuilder(this).setTitle(getString(R.string.watch_day_title, date))
                .setSingleChoiceItems(labels, selected) { dialog, which ->
                    dialog.dismiss()
                    val entry = sameDay[which]
                    if (entry != origin) startActivity(recordingReaderIntent(entry.directory).putExtra("watchRun", entry.run.id))
                }.setNeutralButton(R.string.watch_original_archive) { _, _ ->
                    startActivity(recordingReaderIntent(directory).putExtra(ARCHIVE_ORIGIN, id)
                        .putExtra(OPEN_FULL_TRANSCRIPT, true)
                        .putExtra(ARCHIVE_TIME, origin.run.wallMs).putExtra(ARCHIVE_FILE, current?.name)
                        .putExtra(ARCHIVE_OFFSET, offset))
                }.setNegativeButton(android.R.string.cancel, null).show().also {
                    it.listView.setSelection(selected)
                }
        }
    }
}
