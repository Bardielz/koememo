package dev.koememo.phone.sessions.presentation

import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.TaskMark
import dev.koememo.phone.presentation.TaskStatusText
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.material.appbar.MaterialToolbar
import dev.koememo.phone.LibraryActivity
import dev.koememo.phone.R
import dev.koememo.phone.playback.domain.SessionPlayback
import dev.koememo.phone.playback.domain.AudioTrack
import dev.koememo.phone.playback.presentation.BandText
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.presentation.action
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.sessions.domain.isPhoneSession
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.transcription.infrastructure.lab.RecordingOverviewWorker
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executor

internal const val PLAY_ON_OPEN = "dev.koememo.phone.PLAY_ON_OPEN"

internal class RecordingReaderDetails(
    private val screen: AppCompatActivity,
    private val directory: File,
    private val watchRun: String?,
    private val player: () -> RecordingPlayer,
    private val choice: () -> AsrChoice,
    private val io: Executor,
    private val message: (String) -> Unit,
    private val playAt: (File, Int, String) -> Unit,
    state: Bundle?,
) {
    val summary = RecordingOverviewPanel(screen)
    val summaryStatus = TaskStatusText(screen).apply {
        setTextAppearance(R.style.KoeMeta)
        setPaddingRelative(dp(16), dp(4), dp(16), dp(4))
        visibility = android.view.View.GONE
    }
    private var observedJob: java.util.UUID? = null
    private val names = RecordingNames(screen)
    private lateinit var toolbar: MaterialToolbar
    private val overviewListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
    private var playlist: SessionPlayback? = null
    private var restored = state?.getString("detail_file")?.let(::File)
    private var offset = state?.getInt("detail_offset") ?: 0
    private var runTime: Long? = null
    private var playableClips: List<SessionClip> = emptyList()
    private var fullTranscript = false
    // A library play tap belongs only to this visit, never a recreation or sync refresh.
    private var playOnOpen = state == null && screen.intent.action == PLAY_ON_OPEN

    fun showingTranscript(expanded: Boolean) {
        fullTranscript = expanded
        refresh()
    }

    fun attach(bar: MaterialToolbar) = with(screen) {
        toolbar = bar
        bar.action(getString(R.string.rename_recording)) {
            editRecordingName(names.manualName(directory, watchRun)) { name -> names.save(directory, name, watchRun); refresh() }
        }
        bar.action(getString(R.string.audio_files)) {
            player().pauseForNavigation()
            startActivity(Intent(this, LibraryActivity::class.java).putExtra("segments", directory.path).putExtra("files", true)
                .putExtra("watchRun", watchRun).putExtra("watchRunTitle", toolbar.title?.toString()))
        }
        // Observe the recording and watch run, including automatic work and activity recreation.
        WorkManager.getInstance(this).getWorkInfosByTagLiveData(RecordingOverviewWorker.taskTag(directory, watchRun))
            .observe(this) { jobs ->
                val job = jobs.firstOrNull { it.state == WorkInfo.State.RUNNING }
                    ?: jobs.firstOrNull { !it.state.isFinished }
                    ?: jobs.firstOrNull { it.id == observedJob }
                observedJob = job?.id
                when (job?.state) {
                    WorkInfo.State.RUNNING -> summaryStatus.showStatus(getString(R.string.overview_generating), TaskMark.SUMMARY)
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> summaryStatus.showStatus(getString(R.string.overview_queued))
                    WorkInfo.State.FAILED -> summaryStatus.showStatus(
                        job.outputData.getString("error") ?: getString(R.string.overview_insufficient), TaskMark.INTERRUPTED)
                    else -> summaryStatus.showStatus(null)
                }
                summaryStatus.visibility = if (summaryStatus.text.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
            }
        bar.action(getString(R.string.overview_generate)) {
            val job = RecordingOverviewWorker.enqueue(this, directory, choice(), watchRun, automatic = false)
            if (job == null) message(getString(R.string.overview_needs_model))
            else observedJob = job
        }
        if (watchRun == null) bar.action(getString(R.string.recording_details)) { showRecordingDetails(directory, io) }
        else bar.action(getString(R.string.watch_day_archive)) {
            player().pauseForNavigation()
            showWatchDayArchive(directory, watchRun, io, player().currentFile, player().currentOffset, message)
        }
        bar.action(getString(R.string.dual_timeline)) { showRecordingAlignment(player(), io, message) }
        if (!directory.isPhoneSession()) {
            if (watchRun == null) bar.action(getString(R.string.session_marks)) { showRecordingMarks(directory, message, playAt) }
            bar.action(getString(R.string.session_motion)) { showRecordingContext(directory, playableClips, message, playAt) }
        }
        refresh()
    }

    fun start() {
        names.overviews.registerOnSharedPreferenceChangeListener(overviewListener)
        refresh()
    }

    fun stop() {
        playOnOpen = false
        names.overviews.unregisterOnSharedPreferenceChangeListener(overviewListener)
    }

    private fun refresh() {
        val saved = names.overview(directory, watchRun)
        val name = names.manualName(directory, watchRun) ?: saved?.value?.title
        val locale = screen.resources.configuration.locales[0]
        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
        val date = if (watchRun != null) runTime?.let { format.format(Date(it)) }
            else sessionTitle(directory, locale).takeUnless { it == directory.name }
                ?: directory.lastModified().takeIf { it > 0 }?.let { format.format(Date(it)) }
        val source = screen.sourceName(directory)
        toolbar.title = name ?: date ?: source
        toolbar.subtitle = when {
            name != null && date != null -> "$date · $source"
            name != null || date != null -> source
            else -> null
        }
        if (screen.intent.hasExtra(ARCHIVE_ORIGIN)) {
            toolbar.title = name ?: screen.getString(R.string.watch_original_archive)
            toolbar.subtitle = screen.getString(R.string.archive_from_recording,
                format.format(Date(screen.intent.getLongExtra(ARCHIVE_TIME, 0))))
        }
        if (fullTranscript) {
            if (!screen.intent.hasExtra(ARCHIVE_ORIGIN)) toolbar.subtitle = toolbar.title
            toolbar.setTitle(R.string.full_transcript)
        }
        summary.bind(saved)
        val keywords = saved?.value?.keywords.orEmpty()
        player().setArtworkWords(BandText(keywords, saved?.value?.artworkWords.orEmpty()))
    }

    fun preview(track: AudioTrack, wallMs: Long) {
        if (playlist != null || restored != null || screen.intent.hasExtra("alignedFile") || screen.intent.hasExtra(ARCHIVE_ORIGIN)) return
        bind(SessionPlayback(listOf(track)), emptyList(), wallMs)
    }

    fun bind(audio: SessionPlayback, clips: List<SessionClip>, wallMs: Long? = null, originFiles: Set<String> = emptySet()) {
        if (runTime != wallMs) { runTime = wallMs; refresh() }
        playableClips = clips
        val transport = player()
        val origin = screen.intent.getStringExtra(ARCHIVE_ORIGIN)
        if (origin != null && restored == null && playlist == null) {
            val valid = clips.filter { !it.hashMismatch && it.file.name in originFiles }
            val selected = valid.firstOrNull { it.file.name == screen.intent.getStringExtra(ARCHIVE_FILE) }
            restored = (selected ?: valid.firstOrNull())?.file
            offset = if (selected == null) 0 else screen.intent.getIntExtra(ARCHIVE_OFFSET, 0)
        }
        if (playlist?.tracks != audio.tracks && !transport.updateQueue(audio)) {
            val current = transport.currentFile
            transport.bind(audio, current ?: restored, if (current == null) offset else transport.currentOffset)
            restored = null
        }
        playlist = audio
        if (playOnOpen) {
            playOnOpen = false
            val first = audio.tracks.firstOrNull()
            if (first == null) message(screen.getString(R.string.audio_integrity_error))
            else transport.playFrom(first.file, 0)
        }
        val intent = screen.intent
        intent.getStringExtra("alignedFile")?.let { name ->
            val match = clips.firstOrNull { !it.hashMismatch && it.file.name == name && it.hash == intent.getStringExtra("alignedHash") }
            if (match != null) playAt(match.file, intent.getIntExtra("alignedMs", 0), match.hash)
            else message(screen.getString(R.string.audio_integrity_error))
            intent.removeExtra("alignedFile")
        }
    }

    fun save(state: Bundle) {
        state.putString("detail_file", player().currentFile?.path ?: restored?.path)
        state.putInt("detail_offset", if (player().currentFile == null) offset else player().currentOffset)
    }
}
