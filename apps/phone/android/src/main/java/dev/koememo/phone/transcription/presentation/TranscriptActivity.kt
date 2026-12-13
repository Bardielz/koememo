package dev.koememo.phone.transcription.presentation

import dev.koememo.phone.presentation.TaskMark
import dev.koememo.phone.presentation.TaskStatusText
import io.github.bardielz.fieldsignalkit.android.inference.candidates
import io.github.bardielz.fieldsignalkit.runtime.TaskState
import dev.koememo.phone.sessions.infrastructure.scopedKey
import androidx.work.WorkManager
import dev.koememo.phone.presentation.phoneColors
import androidx.work.WorkInfo
import androidx.lifecycle.LiveData
import dev.koememo.phone.speakers.infrastructure.SessionSpeakers
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptReviewWorker
import dev.koememo.phone.transcription.infrastructure.lab.RecordingOverviewWorker
import android.animation.ValueAnimator
import android.content.Intent
import android.content.SharedPreferences
import dev.koememo.phone.transcription.domain.PlaybackReading
import dev.koememo.phone.transcription.domain.ParagraphBookmark
import dev.koememo.phone.transcription.domain.bookmark
import dev.koememo.phone.transcription.domain.locateBookmarks
import dev.koememo.phone.transcription.infrastructure.TranscriptBookmarks
import dev.koememo.phone.transcription.domain.ReadingCue
import dev.koememo.phone.transcription.domain.speakerIds
import dev.koememo.phone.transcription.presentation.reading.SpeakerLegendView
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.*
import dev.koememo.phone.presentation.PhoneActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R
import dev.koememo.phone.transcription.infrastructure.offline.transcriptionScope
import dev.koememo.phone.transcription.infrastructure.offline.TranscriptionQueue
import dev.koememo.phone.sessions.presentation.description
import dev.koememo.phone.SpeakerActivity
import dev.koememo.phone.TranscriptLabActivity
import io.github.bardielz.fieldsignalkit.android.inference.AndroidInference
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.playback.infrastructure.sessionPlayback
import dev.koememo.phone.playback.infrastructure.firstVerifiedWatchTrack
import dev.koememo.phone.sessions.presentation.RecordingHealthPanel
import dev.koememo.phone.sessions.domain.HealthInterval
import dev.koememo.phone.sessions.presentation.RecordingReaderDetails
import dev.koememo.phone.sessions.presentation.ARCHIVE_ORIGIN
import dev.koememo.phone.sessions.presentation.ARCHIVE_FILE
import dev.koememo.phone.sessions.presentation.ARCHIVE_OFFSET
import dev.koememo.phone.sessions.presentation.RecordingTranscriptPanel
import dev.koememo.phone.sessions.presentation.OPEN_FULL_TRANSCRIPT
import dev.koememo.phone.presentation.action
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.navigationBar
import dev.koememo.phone.sessions.domain.AudioSession
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.sessions.infrastructure.WatchRecordingIndex
import dev.koememo.phone.playback.domain.SessionPlayback
import dev.koememo.phone.sessions.infrastructure.isAudioSegment
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.sessions.presentation.sessionTitle
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.speakers.infrastructure.SpeakerMethod
import dev.koememo.phone.speakers.infrastructure.SpeakerStore
import dev.koememo.phone.transcription.domain.ActionSource
import dev.koememo.phone.transcription.domain.SessionActionItem
import dev.koememo.phone.transcription.domain.SessionCommitments
import dev.koememo.phone.transcription.infrastructure.ActionItemStore
import dev.koememo.phone.sync.infrastructure.RecordingSyncService
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.domain.ReadingPart
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as MaterialR
import dev.koememo.phone.transcription.domain.sourceTime
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptBackend
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptModel
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.defaultAsr
import dev.koememo.phone.transcription.infrastructure.offline.rememberTranscript
import dev.koememo.phone.transcription.infrastructure.offline.savedChoice
import dev.koememo.phone.transcription.infrastructure.offline.versionPreference
import dev.koememo.phone.transcription.infrastructure.offline.AsrFamily
import dev.koememo.phone.transcription.infrastructure.offline.AsrProcessor
import dev.koememo.phone.transcription.infrastructure.offline.LocalTranscription
import dev.koememo.phone.transcription.infrastructure.offline.OfflineTranscriptionJob
import dev.koememo.phone.transcription.infrastructure.ManuscriptPage
import dev.koememo.phone.transcription.infrastructure.captionRepairKey
import dev.koememo.phone.transcription.infrastructure.manuscriptPage
import dev.koememo.phone.transcription.infrastructure.savedCaptions
import dev.koememo.phone.transcription.presentation.reading.ParagraphRail
import dev.koememo.phone.transcription.presentation.reading.ParagraphExcerpt
import dev.koememo.phone.transcription.presentation.reading.ParagraphRailLayout
import dev.koememo.phone.transcription.application.LiveCaptionSession
import dev.koememo.phone.transcription.domain.sentenceEnds
import dev.koememo.phone.transcription.domain.intervalSpeaker
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.phone.transcription.domain.CaptionAudio
import dev.koememo.phone.transcription.domain.CaptionClock
import dev.koememo.phone.transcription.domain.SavedCaption
import dev.koememo.phone.transcription.domain.ManuscriptRow
import dev.koememo.phone.transcription.domain.MediaRange
import dev.koememo.phone.transcription.domain.manuscriptRows
import dev.koememo.phone.transcription.infrastructure.CaptionNotes
import dev.koememo.phone.transcription.infrastructure.offline.repairCaptionGap
import dev.koememo.phone.transcription.infrastructure.CaptionJournal
import dev.koememo.sync.RunTimeline
import dev.koememo.sync.MarkPosition
import dev.koememo.sync.sha256
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import org.json.JSONObject

abstract class TranscriptActivity : PhoneActivity() {
    private lateinit var sessionSpeakers: SessionSpeakers
    private lateinit var speakerStatus: TextView
    private lateinit var reviewStatus: TextView
    private var reviewJobs: LiveData<List<WorkInfo>>? = null
    private var speakerRunning = false
    private lateinit var target: File
    private lateinit var status: TaskStatusText
    private lateinit var action: MaterialButton
    private var actionItemsMenu: android.view.MenuItem? = null
    private lateinit var originalCaptions: android.view.MenuItem
    private lateinit var noMatches: TextView
    private var beforeSearchKey: String? = null
    private var beforeSearchTop = 0
    private val closeSearchOnBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { toggleSearch() }
    }
    private val closeExcerptOnBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { rail.dismissPreview() }
    }
    private lateinit var legend: SpeakerLegendView
    private var activeSpeaker: Int? = null
    private var rowVoices = emptyList<List<Int>>()
    private var speakerEntries = emptyList<SpeakerLegendView.Entry>()
    private lateinit var transcribeMenu: android.view.MenuItem
    private var restoreKey: String? = null
    private var restoreTop = 0
    private var expectedWatchClips = 0
    private val watchRun get() = intent.getStringExtra("watchRun")
    private val watchIndex = WatchRecordingIndex()
    private var pendingArchivePosition = false
    private var originFiles = emptySet<String>()
    private var awaitingRunFiles = true
    private var missingRunTimeline = false
    private val refreshRun = Runnable { if (visible && awaitingRunFiles) load() }
    private val bookmarkStore by lazy { TranscriptBookmarks(this, target, watchRun) }
    private var bookmarks = emptyList<ParagraphBookmark>()
    private var bookmarkLocations = emptyMap<String, Int>()
    private var bookmarkedRows: Map<ManuscriptRow, Set<String>> = emptyMap()
    private lateinit var modelAction: android.view.MenuItem
    private var choice = AsrChoice.legacy
    private var discoverVersion = false
    private val modelSettings by lazy { getSharedPreferences("asr-model", MODE_PRIVATE) }
    private lateinit var search: EditText
    private lateinit var player: RecordingPlayer
    private var recording: RecordingReaderDetails? = null
    private var healthPanel: RecordingHealthPanel? = null
    private var selectedHealthLine: TranscriptLine? = null
    private var selectedHealthCaption: LiveLine? = null
    private var transcriptPanel: RecordingTranscriptPanel? = null
    private var trackHashes = emptyMap<File, String>()
    private val io = Executors.newSingleThreadExecutor()
    private var catalog: AudioSession? = null // Owned by io.
    private lateinit var speakerData: JSONObject
    private lateinit var speakerNames: JSONObject
    private var ready = false
    private var importing = false
    private val syncState by lazy { getSharedPreferences("sync_state", MODE_PRIVATE) }
    private val syncListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "active" && !RecordingSyncService.running) load()
    }
    private var visible = false
    private val pages = linkedMapOf<File, ManuscriptPage>()
    private val adapter = Lines()
    private var captions = emptyList<SavedCaption>()
    private var clockRun: RunTimeline? = null
    private val repairWorker = Executors.newSingleThreadExecutor()
    private var pendingGap: String? = null
    private var repairing = false
    private var captionReadFailed = false
    private val readingSettings by lazy { getSharedPreferences("transcript-reading", MODE_PRIVATE) }
    private lateinit var readingArea: LinearLayout
    private lateinit var readingFrame: FrameLayout
    private var playerPreference: Boolean? = null
    private var detailPlayerCollapsed = false
    private var settingPlayerMode = false
    private lateinit var rail: ParagraphRail
    private lateinit var list: ListView
    private val firstManuscriptPosition get() = list.firstVisiblePosition - list.headerViewsCount
    private var manuscript = emptyList<ManuscriptRow>()
    private var shown = emptyList<ManuscriptRow>()
    private var playbackReading = PlaybackReading(emptyList())
    private var playingHash = ""
    private var cue: ReadingCue? = null
    private var followPlayback = true
    private lateinit var resumeReading: Button
    private var animate: TranscriptLine? = null
    private val changed: (File?) -> Unit = { file ->
        if (file == null) controls()
        else if ((target.isDirectory && file.parentFile == target) || target == file) load(file)
    }

    private var touched: TranscriptLine? = null
    private val clock = DateFormat.getTimeInstance(DateFormat.MEDIUM)
    private fun time(line: TranscriptLine) = line.wall?.let { clock.format(Date(it)) } ?: sourceTime(line.start)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        target = File(intent.getStringExtra("path").orEmpty()).canonicalFile
        val directory = if (target.isDirectory) target else target.parentFile
        val root = File(filesDir, "audio").canonicalFile
        if (directory == null || directory == root || !directory.toPath().startsWith(root.toPath()) ||
            !(target.isDirectory || target.isAudioSegment())) { finish(); return }
        pendingGap = state?.getString("pending_gap")
        beforeSearchKey = state?.getString("before_search_key")
        beforeSearchTop = state?.getInt("before_search_top") ?: 0
        activeSpeaker = state?.getInt("reader_speaker")?.takeIf { it > 0 }
        restoreKey = state?.getString("reading_key")
        restoreTop = state?.getInt("reading_top") ?: 0
        pendingArchivePosition = state?.getBoolean("pending_archive_position") ?: intent.hasExtra(ARCHIVE_ORIGIN)
        sessionSpeakers = SessionSpeakers(this, directory, watchRun)
        if (target.isDirectory && intent.getBooleanExtra("recordingDetail", false)) {
            healthPanel = RecordingHealthPanel(this) { adapter.notifyDataSetChanged() }
            recording = RecordingReaderDetails(this, target, watchRun, { player }, { choice }, io,
                { text -> status.showStatus(text) }, { file, offset, hash ->
                    io.execute {
                        catalog?.clips?.firstOrNull { it.file == file && it.hash == hash }?.let { playVerified(it, offset) }
                    }
                }, state)
        }
        val saved = OfflineTranscriptionJob.choice(this, target, watchRun)
            ?: state?.getString("reader_engine")?.let { AsrChoice.known(it) }
            ?: modelSettings.getString(versionPreference(target.path, watchRun), null)?.let { AsrChoice.known(it) }
        discoverVersion = saved == null
        choice = saved ?: defaultAsr()
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isFocusableInTouchMode = true }
        layout.setOnApplyWindowInsetsListener { view, insets ->
            val safe = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom); insets
        }
        player = RecordingPlayer(this, showSeekBar = recording != null)
        val header = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layout.addView(header)
        val reader = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        header.addView(navigationBar(getString(R.string.transcript), back = true).apply {
            setNavigationOnClickListener { readerBack() }
            subtitle = if (target.isDirectory) RecordingNames(this@TranscriptActivity).get(target)
                ?: sessionTitle(target, resources.configuration.locales[0]) else target.name
            recording?.attach(this)
            healthPanel?.let { panel -> action(getString(R.string.health_title)) { panel.configure() } }
            action(getString(R.string.reader_search), true) { transcriptPanel?.open(); toggleSearch() }.setIcon(R.drawable.ic_search_recordings)
            transcribeMenu = action(getString(R.string.improve_transcript)) { onTranscriptionAction() }
            originalCaptions = action(getString(R.string.recorded_wording)) { showRecordedWording() }
            originalCaptions.isVisible = false
            if (target.isDirectory && watchRun == null) {
                actionItemsMenu = action(getString(R.string.action_items)) { showActionItems() }.apply { isEnabled = false }
            }
            if (target.isDirectory) action(getString(R.string.share_to_notes)) {
                val screen = this@TranscriptActivity
                val names = RecordingNames(screen)
                val summary = names.overview(target, watchRun)?.value
                if (summary == null) {
                    android.widget.Toast.makeText(screen, R.string.share_needs_summary, android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    val label = names.manualName(target, watchRun) ?: summary.title
                    val content = listOf(label, summary.summary, summary.keywords.joinToString(" · ")).joinToString("\n\n")
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, label).putExtra(Intent.EXTRA_TEXT, content)
                    startActivity(Intent.createChooser(send, getString(R.string.share_to_notes)))
                }
            }
            modelAction = action(getString(R.string.transcript_model)) { selectModel() }
            action(getString(R.string.reader_bookmarks)) { transcriptPanel?.open(); showBookmarks() }
            action(getString(R.string.reader_rail_side)) { transcriptPanel?.open(); chooseRailSide() }
            if (watchRun == null) action(getString(R.string.batch_queue)) { showTranscriptionQueue() }
            if (watchRun == null) action(getString(R.string.batch_schedule)) {
                MaterialAlertDialogBuilder(this@TranscriptActivity)
                    .setTitle(R.string.batch_schedule)
                    .setSingleChoiceItems(arrayOf(getString(R.string.batch_anytime), getString(R.string.batch_charging)),
                        if (OfflineTranscriptionJob.chargingOnly(this@TranscriptActivity)) 1 else 0) { dialog, which ->
                        OfflineTranscriptionJob.setChargingOnly(this@TranscriptActivity, which == 1)
                        dialog.dismiss()
                    }.show()
            }
            if (target.isDirectory && PhoneExperiments.enabled(this@TranscriptActivity) &&
                TranscriptModel.entries.any { model ->
                    TranscriptBackend.entries.any { backends.offers(it.capability(model.embedding)) }
                }) action("文字稿实验") {
                player.pauseForNavigation()
                startActivity(Intent(this@TranscriptActivity, TranscriptLabActivity::class.java)
                    .putExtra("directory", directory.path).putExtra("engine", choice.key).putExtra("watchRun", watchRun))
            }
            action(getString(R.string.speaker_menu)) { speakerMenu() }
            if (PhoneExperiments.enabled(this@TranscriptActivity))
                action(getString(R.string.review_menu)) { reviewMenu() }
        })
        status = TaskStatusText(this).apply { setPadding(dp(16), dp(4), dp(16), dp(4)) }
        status.setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyMedium)
        status.setTextColor(MaterialColors.getColor(status, MaterialR.attr.colorOnSurfaceVariant))
        status.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                status.visibility = if (s.isNullOrBlank()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        action = MaterialButton(this).apply {
            setOnClickListener { onTranscriptionAction() }
            isAllCaps = false
            cornerRadius = dp(14)
            stateListAnimator = null
            elevation = 0f
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                MaterialColors.getColor(this, MaterialR.attr.colorSurfaceContainerHigh))
            val ink = MaterialColors.getColor(this, MaterialR.attr.colorOnSurface)
            setTextColor(ink)
            iconTint = android.content.res.ColorStateList.valueOf(ink)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        }
        search = EditText(this).apply {
            setSingleLine()
            setHint(R.string.reader_search)
            setText(state?.getString("query").orEmpty())
            visibility = if (text.isNotEmpty() || state?.getBoolean("search_open") == true) View.VISIBLE else View.GONE
        }
        val transcription = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            recording?.summaryStatus?.let { addView(it) }
            addView(status)
            addView(action, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(6), dp(2), dp(6), dp(8))
            })
        }
        if (recording == null) header.addView(transcription)
        speakerStatus = TextView(this).apply { setPadding(dp(16), 0, dp(16), 0) }
        reviewStatus = TextView(this).apply { setPadding(dp(16), 0, dp(16), 0) }
        header.addView(speakerStatus)
        header.addView(reviewStatus)
        closeSearchOnBack.isEnabled = search.visibility == View.VISIBLE
        onBackPressedDispatcher.addCallback(this, closeSearchOnBack)
        onBackPressedDispatcher.addCallback(this, closeExcerptOnBack)
        reader.addView(search)
        legend = SpeakerLegendView(this)
        reader.addView(legend)
        list = ListView(this).apply {
            divider = null
            isVerticalScrollBarEnabled = false
            // Initial captions and offline pages arrive asynchronously. Keep a newly opened
            // recording at its first paragraph; playback has its own follow logic.
            transcriptMode = if (recording != null) AbsListView.TRANSCRIPT_MODE_DISABLED else AbsListView.TRANSCRIPT_MODE_NORMAL
            adapter = this@TranscriptActivity.adapter
            setOnItemClickListener { _, _, position, _ ->
                val index = position - headerViewsCount
                when (val item = shown[index]) {
                    is ManuscriptRow.Caption -> if (item.value.line.kind == "gap" && item.value.repair == null)
                        gapMenu(item.value) else playCaption(item.value.line)
                    is ManuscriptRow.Paragraph -> chooseWindow(item.parts.map { it.line }, false)
                }
            }
            setOnItemLongClickListener { _, _, position, _ ->
                val index = position - headerViewsCount
                when (val item = shown[index]) {
                    is ManuscriptRow.Caption -> if (item.value.line.kind == "sentence" || item.value.repair != null)
                        editCaption(item.value) else gapMenu(item.value)
                    is ManuscriptRow.Paragraph -> chooseWindow(item.parts.map { it.line }, true)
                }
                true
            }
            var dismissingExcerpt = false
            setOnTouchListener { _, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) dismissingExcerpt = rail.dismissPreview()
                if (dismissingExcerpt) return@setOnTouchListener true
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                    val position = pointToPosition(event.x.toInt(), event.y.toInt())
                    val row = getChildAt(position - firstVisiblePosition) as? CaptionRow
                    val y = event.y - (row?.top ?: 0)
                    val label = if (row == null) null else if (y < row.words.top) row.time else row.words
                    val offset = label?.getOffsetForPosition(event.x - (row?.left ?: 0) - label.left, y - label.top)
                    val text = label?.text as? android.text.Spanned
                    touched = if (text != null && offset != null && offset in 0..text.length)
                        text.getSpans(offset, offset, TranscriptLine::class.java).lastOrNull() else null
                }
                false
            }
        }
        rail = ParagraphRail(this) { index -> pauseFollowing(); list.setSelectionFromTop(index + list.headerViewsCount, 0) }.apply {
            visibility = View.GONE
            excerptFor = ::readingPreview
            positionLabel = { readingPosition(it) }
            minuteLabel = { readingPosition(it, precise = false) }
            onPinned = { closeExcerptOnBack.isEnabled = it }
            isBookmarked = { index -> shown.getOrNull(index) in bookmarkedRows }
            toggleBookmark = ::toggleParagraphBookmark
        }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) pauseFollowing()
            }
            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                val bottom = first > 0 && first + visible == total && !view.canScrollVertically(1)
                rail.update(total - list.headerViewsCount, ((if (bottom) total - 1 else first) - list.headerViewsCount).coerceAtLeast(0))
            }
        })
        readingArea = ParagraphRailLayout(this, rail, list).apply {
            addView(list, LinearLayout.LayoutParams(0, -1, 1f))
        }
        placeRail(readingSettings.getBoolean("rail_right", false))
        readingFrame = FrameLayout(this).apply { addView(readingArea, FrameLayout.LayoutParams(-1, -1)) }
        noMatches = TextView(this).apply {
            setText(R.string.reader_no_matches)
            setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyMedium)
            setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
            gravity = android.view.Gravity.CENTER
            visibility = View.GONE
        }
        readingFrame.addView(noMatches, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.CENTER))
        reader.addView(readingFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        resumeReading = com.google.android.material.button.MaterialButton(this, null, MaterialR.attr.materialButtonTonalStyle).apply {
            setText(R.string.transcript_return_playback)
            visibility = View.GONE
            setOnClickListener {
                followPlayback = true
                visibility = View.GONE
                cue?.let { followRow(it.row, true) }
            }
        }
        readingFrame.addView(resumeReading, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or
            android.view.Gravity.CENTER_HORIZONTAL).apply { bottomMargin = readingFrame.dp(8) })
        val detail = recording
        if (detail == null) {
            layout.addView(reader, LinearLayout.LayoutParams(-1, 0, 1f))
            readingFrame.addView(player, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
        } else {
            transcriptPanel = RecordingTranscriptPanel(this, header, reader, readingFrame, player, detail.summary, transcription, healthPanel?.view, {
                val full = transcriptPanel?.expanded == true
                detail.showingTranscript(full)
                controls()
                if (!full) {
                    rail.dismissPreview()
                    if (search.visibility == View.VISIBLE) toggleSearch()
                }
                updatePlayerMode()
                if (full && followPlayback) cue?.let { followRow(it.row, true) }
            }, ::readerBack).also { layout.addView(it, LinearLayout.LayoutParams(-1, 0, 1f)) }
        }
        list.clipToPadding = false
        playerPreference = state?.takeIf { it.containsKey("reader_player_collapsed") }?.getBoolean("reader_player_collapsed")
        detailPlayerCollapsed = state?.getBoolean("detail_player_collapsed") ?: false
        player.onCollapsedChanged = { collapsed ->
            if (!settingPlayerMode) {
                if (transcriptPanel?.expanded == false) detailPlayerCollapsed = collapsed else playerPreference = collapsed
            }
            positionPlayer()
        }
        readingFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sizeReadingArea() }
        player.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (player.parent === readingFrame) sizeReadingArea()
        }
        player.onPosition = ::playbackPosition
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = filter()
            override fun afterTextChanged(s: Editable?) {}
        })
        setContentView(layout)
        if (state?.getBoolean("full_transcript") ?: intent.getBooleanExtra(OPEN_FULL_TRANSCRIPT, false)) transcriptPanel?.open()
        var lastDone = -1
        sessionSpeakers.observe().observe(this) { jobs ->
            val work = jobs.firstOrNull { !it.state.isFinished }
            speakerRunning = work != null
            val done = work?.progress?.getInt("done", 0) ?: -1
            speakerStatus.text = when {
                work == null -> jobs.firstOrNull()?.outputData?.getString("error")
                work.progress.getInt("total", 0) == 0 -> getString(R.string.speaker_preparing)
                else -> getString(R.string.speaker_progress, done, work.progress.getInt("total", 0), work.progress.getInt("ms", 0) / 1000)
            }
            speakerStatus.visibility = if (speakerStatus.text.isNullOrBlank()) View.GONE else View.VISIBLE
            if (done != lastDone && visible) load()
            lastDone = done
        }
        observeReview()
        if (watchRun != null) RecordingSyncService.libraryChanged.observe(this) {
            if (visible && awaitingRunFiles) {
                list.removeCallbacks(refreshRun)
                list.postDelayed(refreshRun, 600)
            }
        }
        controls()
    }
    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        TranscriptionQueue.reconcile(this)
        visible = true
        recording?.start()
        healthPanel?.start()
        OfflineTranscriptionJob.listeners.add(changed)
        syncState.registerOnSharedPreferenceChangeListener(syncListener)
        load()
    }
    override fun onStop() {
        if (::list.isInitialized) list.removeCallbacks(refreshRun)
        recording?.stop()
        healthPanel?.stop()
        OfflineTranscriptionJob.listeners.remove(changed)
        syncState.unregisterOnSharedPreferenceChangeListener(syncListener)
        visible = false
        super.onStop()
    }
    override fun onDestroy() {
        transcriptPanel?.close()
        repairWorker.shutdownNow()
        io.shutdownNow()
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putBoolean("full_transcript", transcriptPanel?.expanded == true)
        state.putBoolean("detail_player_collapsed", detailPlayerCollapsed)
        playerPreference?.let { state.putBoolean("reader_player_collapsed", it) }
        recording?.save(state)
        state.putBoolean("pending_archive_position", pendingArchivePosition)
        state.putString("pending_gap", pendingGap)
        state.putString("reader_engine", choice.key)
        if (::search.isInitialized) {
            state.putString("query", search.text.toString())
            state.putString("before_search_key", beforeSearchKey)
            state.putInt("before_search_top", beforeSearchTop)
            state.putInt("reader_speaker", activeSpeaker ?: 0)
            state.putBoolean("search_open", search.visibility == View.VISIBLE)
            state.putString("reading_key", shown.getOrNull(firstManuscriptPosition)?.let(::readingKey) ?: restoreKey)
            state.putInt("reading_top", list.getChildAt(0)?.top ?: restoreTop)
        }
    }

    private fun refreshBookmarks() {
        bookmarks = bookmarkStore.read()
        bookmarkLocations = locateBookmarks(manuscript, bookmarks)
        bookmarkedRows = java.util.IdentityHashMap<ManuscriptRow, Set<String>>().apply {
            for ((key, i) in bookmarkLocations) {
                val row = manuscript[i]
                put(row, get(row).orEmpty() + key)
            }
        }
    }

    private fun bookmarkExcerpt(row: ManuscriptRow): String {
        val text = when (row) {
            is ManuscriptRow.Caption -> captionText(row.value)
            is ManuscriptRow.Paragraph -> row.parts.joinToString("") { it.text }
        }.replace(Regex("\\s+"), " ").trim()
        val end = text.offsetByCodePoints(0, minOf(72, text.codePointCount(0, text.length)))
        return text.take(end) + if (end < text.length) "…" else ""
    }

    private fun toggleParagraphBookmark(index: Int) {
        val row = shown.getOrNull(index) ?: return
        val previous = bookmarkedRows[row].orEmpty()
        if (previous.isEmpty()) bookmarkStore.update(add = row.bookmark(bookmarkExcerpt(row)))
        else bookmarkStore.update(remove = previous)
        refreshBookmarks()
        rail.invalidate()
    }

    private fun showBookmarks() {
        refreshBookmarks()
        val items = bookmarks.sortedBy { bookmarkLocations[it.key] ?: Int.MAX_VALUE }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.reader_bookmarks)
            .setNegativeButton(R.string.close, null)
        if (items.isEmpty()) dialog.setMessage(R.string.reader_bookmarks_empty) else {
            val labels = items.map { mark ->
                val index = bookmarkLocations[mark.key]
                if (index == null) getString(R.string.reader_bookmark_missing, mark.excerpt) else {
                    val row = manuscript[index]
                    val speakers = when (row) {
                        is ManuscriptRow.Caption -> row.value.speaker
                        is ManuscriptRow.Paragraph -> row.parts.map { it.line.speaker }.filter(String::isNotBlank)
                            .distinct().joinToString(" · ")
                    }
                    listOf(getString(R.string.rail_paragraph, index + 1), speakers).filter(String::isNotBlank)
                        .joinToString(" · ") + "\n" + bookmarkExcerpt(row)
                }
            }
            dialog.setItems(labels.toTypedArray()) { _, index ->
                val mark = items[index]
                val row = bookmarkLocations[mark.key]?.let(manuscript::get)
                if (row == null) {
                    MaterialAlertDialogBuilder(this).setMessage(getString(R.string.reader_bookmark_missing, mark.excerpt))
                        .setNegativeButton(R.string.close, null)
                        .setPositiveButton(R.string.reader_bookmark_remove) { _, _ ->
                            bookmarkStore.update(remove = setOf(mark.key))
                            refreshBookmarks()
                        }.show()
                } else {
                    pauseFollowing()
                    rail.dismissPreview()
                    if (row !in shown) {
                        if (activeSpeaker != null && activeSpeaker !in row.speakerIds()) {
                            activeSpeaker = null
                            bindLegend()
                            filter()
                        }
                        if (row !in shown && search.text.isNotEmpty()) search.setText("")
                    }
                    val position = shown.indexOfFirst { it === row }
                    if (position >= 0) {
                        if (search.visibility == View.VISIBLE) {
                            beforeSearchKey = readingKey(row)
                            beforeSearchTop = 0
                            getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                                .hideSoftInputFromWindow(search.windowToken, 0)
                        }
                        // ListView can scroll to the bottom as a cleared filter expands the adapter.
                        if (list.isLayoutRequested) {
                            androidx.core.view.OneShotPreDrawListener.add(list) {
                                val current = shown.indexOfFirst { it === row }
                                if (current >= 0) list.setSelectionFromTop(current + list.headerViewsCount, 0)
                            }
                        } else list.setSelectionFromTop(position + list.headerViewsCount, 0)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun chooseRailSide() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.reader_rail_side)
            .setSingleChoiceItems(arrayOf(getString(R.string.reader_left), getString(R.string.reader_right)), if (readingSettings.getBoolean("rail_right", false)) 1 else 0) { dialog, index ->
                val right = index == 1
                readingSettings.edit().putBoolean("rail_right", right).apply()
                placeRail(right)
                dialog.dismiss()
            }.show()
    }
    private fun placeRail(right: Boolean) {
        // These are physical sides, even when the document is displayed in a RTL locale.
        if (rail.parent === readingArea) readingArea.removeView(rail)
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        readingArea.addView(rail, if (right != rtl) 1 else 0,
            LinearLayout.LayoutParams(rail.preferredWidth, ViewGroup.LayoutParams.MATCH_PARENT))
        if (::readingFrame.isInitialized) positionPlayer()
    }

    private fun updatePlayerMode() {
        val hasText = manuscript.isNotEmpty()
        val detail = transcriptPanel?.expanded == false
        settingPlayerMode = true
        try {
            player.setRecordingBand(detail)
            player.setCollapsible(recording != null || hasText)
            player.setCollapsed(if (detail) detailPlayerCollapsed else playerPreference ?: hasText)
            player.setSeekBarVisible(detail || (recording != null && !hasText))
        } finally {
            settingPlayerMode = false
        }
        positionPlayer()
    }

    private fun positionPlayer() {
        val params = player.layoutParams as? FrameLayout.LayoutParams ?: return
        val collapsed = player.isCollapsed
        val width = if (collapsed) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
        val edge = if (readingSettings.getBoolean("rail_right", false)) android.view.Gravity.LEFT else android.view.Gravity.RIGHT
        val gravity = android.view.Gravity.BOTTOM or if (collapsed) edge else android.view.Gravity.CENTER_HORIZONTAL
        if (params.width != width || params.gravity != gravity) {
            params.width = width
            params.gravity = gravity
            player.layoutParams = params
        }
        if (player.parent === readingFrame) sizeReadingArea()
    }

    private fun sizeReadingArea() {
        val height = if (player.visibility == View.VISIBLE) player.height else 0
        val collapsed = player.isCollapsed
        val content = readingArea.layoutParams as FrameLayout.LayoutParams
        val reserved = if (collapsed) 0 else height
        if (content.bottomMargin != reserved) {
            content.bottomMargin = reserved
            readingArea.layoutParams = content
        }
        val clearance = if (collapsed) height else 0
        if (list.paddingBottom != clearance) list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, clearance)
        val follow = resumeReading.layoutParams as FrameLayout.LayoutParams
        val followMargin = height + readingFrame.dp(4)
        if (follow.bottomMargin != followMargin) {
            follow.bottomMargin = followMargin
            resumeReading.layoutParams = follow
        }
    }

    private fun load(changedFile: File? = null) {
        val selectedModel = choice
        val discover = discoverVersion && changedFile == null
        val runId = watchRun
        val previewAudio = runId != null && changedFile == null && recording != null && player.currentFile == null
        val previewCaptions = runId == null && !ready && captions.isEmpty() && target.isDirectory && changedFile == null
        io.execute {
            try {
                val directory = if (target.isDirectory) target else target.parentFile!!
                val scope = runId?.let { id -> watchIndex.runs(directory).firstOrNull { it.id == id } }
                if (runId != null && scope == null) {
                    catalog = null
                    ui {
                        missingRunTimeline = true
                        awaitingRunFiles = true
                        ready = false
                        pages.clear()
                        captions = emptyList()
                        clockRun = null
                        trackHashes = emptyMap()
                        healthPanel?.bind(null, "")
                        recording?.bind(SessionPlayback(emptyList()), emptyList())
                        rebuild()
                        controls()
                    }
                    return@execute
                }
                if (previewAudio && scope != null) {
                    runCatching { firstVerifiedWatchTrack(directory, scope) }.getOrNull()?.let { track ->
                        ui { recording?.preview(track, scope.wallMs) }
                    }
                }
                val journal: Result<List<LiveLine>>? = if (scope == null && changedFile == null && target.isDirectory) runCatching {
                    if (File(target, CaptionJournal.FILE).isFile) CaptionJournal(target).read() else emptyList()
                } else null
                val captured = journal?.getOrNull().orEmpty()
                if (previewCaptions && captured.isNotEmpty()) {
                    val notes = CaptionNotes(target).read()
                    val preview = captured.map { line ->
                        val edit = notes.optJSONObject(CaptionNotes.key(line))?.opt("edit") as? String
                        SavedCaption(line, emptyList(), edit, null, "")
                    }
                    ui {
                        if (!ready && selectedModel == choice && captions.isEmpty()) {
                            captions = preview
                            rebuild()
                            controls()
                        }
                    }
                }
                val session = if (changedFile == null) {
                    val speakers = SpeakerStore(this, directory, sessionSpeakers.method(), watchRun)
                    speakerData = speakers.analysis()
                    speakerNames = speakers.names()
                    loadAudioSession(directory, target.takeUnless { it == directory }, scope).also { catalog = it }
                } else catalog ?: return@execute
                if (recording != null && changedFile == null) {
                    val audio = sessionPlayback(directory, session)
                    val run = session.runs.singleOrNull()
                    val period = run?.endWallMs?.takeIf { it > run.wallMs }?.let { HealthInterval(run.wallMs, it) }
                    val windows = session.mapped.flatMap { it.span!!.windows.values }
                    val localSummary = if (windows.isEmpty()) "" else {
                        val motion = windows.count { it.motionCount > 0 }
                        val valid = windows.sumOf { it.validHeartCount }
                        val heart = when {
                            valid > 0 -> getString(R.string.health_local_valid, valid)
                            windows.any { it.heartCount > 0 } -> getString(R.string.health_local_invalid)
                            else -> getString(R.string.health_local_absent)
                        }
                        getString(R.string.health_local_summary, motion, heart)
                    }
                    val hashes = session.clips.filterNot { it.hashMismatch }.associate { it.file to it.hash }
                    val origin = intent.getStringExtra(ARCHIVE_ORIGIN)?.let { id ->
                        watchIndex.runs(directory).firstOrNull { it.id == id }
                    }
                    ui {
                        originFiles = origin?.files.orEmpty()
                        trackHashes = hashes
                        awaitingRunFiles = scope != null && hashes.size < scope.files.size
                        recording?.bind(audio, session.clips, scope?.wallMs, originFiles)
                        healthPanel?.bind(period, localSummary)
                    }
                }
                val live = journal?.mapCatching { savedCaptions(target, session, it, speakerData, speakerNames) }
                val changedHash = session.clips.firstOrNull { it.file == changedFile }?.hash
                val selected = session.clips.filter { (target == directory || it.file == target) &&
                    (changedFile == null || it.hash == changedHash) }
                val restored = if (discover) savedChoice(filesDir, selected, selectedModel) else null
                val result = selected.associate { clip -> clip.file to try {
                    manuscriptPage(clip, restored ?: selectedModel, speakerData, speakerNames, session.runs.singleOrNull())
                } catch (e: Exception) { ManuscriptPage(false, emptyList(), "${clip.file.name} · ${e.localizedMessage}") } }
                ui {
                    if (selectedModel != choice) return@ui
                    if (discover && selected.isNotEmpty()) discoverVersion = false
                    if (restored != null && restored != choice) {
                        choice = restored
                        observeReview()
                    }
                    if (result.values.any { it.complete || it.lines.isNotEmpty() }) {
                        rememberTranscript(target.path, runId, choice)
                    }
                    val previousSize = pages[changedFile]?.lines?.size ?: 0
                    val redraw = changedFile == null || result.any { (file, page) -> pages[file] != page }
                    clockRun = session.runs.singleOrNull()
                    if (live != null) {
                        captions = live.getOrDefault(emptyList())
                        captionReadFailed = live.isFailure
                    }
                    expectedWatchClips = scope?.files?.size ?: 0
                    if (changedFile == null) pages.clear()
                    pages.putAll(result)
                    if (changedFile != null) animate = pages[changedFile]?.lines?.takeIf { it.size > previousSize }?.lastOrNull()
                    ready = true
                    actionItemsMenu?.isEnabled = true
                    if (redraw) rebuild()
                    controls()
                }
            } catch (e: Exception) { ui { status.showStatus("无法读取文字稿 · ${e.localizedMessage}", TaskMark.INTERRUPTED) } }
        }
    }
    private fun rebuild() {
        val position = firstManuscriptPosition
        val anchor = shown.getOrNull(position)?.takeIf { position > 0 }
        val top = list.getChildAt(0)?.top ?: 0
        manuscript = manuscriptRows(clockRun, pages.values.flatMap { it.lines }, captions,
            pages.values.flatMap { it.processed }, pages.values.flatMap { it.speech })
        transcriptPanel?.bind(transcriptExcerpt(manuscript), manuscript.isNotEmpty())
        refreshBookmarks()
        rowVoices = manuscript.map { it.speakerIds() }
        speakerEntries = rowVoices.flatten().distinct().sorted().map { id ->
            SpeakerLegendView.Entry(id, SpeakerStore.display(id, speakerNames), speakerSwatches[(id - 1) % speakerSwatches.size])
        }
        if (ready && speakerEntries.none { it.id == activeSpeaker }) activeSpeaker = null
        bindLegend()
        filter()
        if (anchor != null) {
            fun location(item: ManuscriptRow): Long? = when (item) {
                is ManuscriptRow.Caption -> item.value.range?.from
                is ManuscriptRow.Paragraph -> item.parts.first().line.let { line ->
                    line.clip.span?.startUs?.plus(line.start * 1000L)
                }
            }
            val exact = shown.indexOf(anchor)
            val time = location(anchor)
            val index = if (exact >= 0) exact else if (time == null) -1 else
                shown.indexOfLast { item -> location(item)?.let { it <= time } == true }
            if (index >= 0 && index != position) list.setSelectionFromTop(index + list.headerViewsCount, top)
        }
        if (ready && pendingArchivePosition) {
            pendingArchivePosition = false
            val file = trackHashes.keys.firstOrNull { it.name == intent.getStringExtra(ARCHIVE_FILE) && it.name in originFiles }
            val row = file?.let { playbackReading.at(it, trackHashes.getValue(it), intent.getIntExtra(ARCHIVE_OFFSET, 0))?.row }
                ?: shown.indexOfFirst { item -> when (item) {
                    is ManuscriptRow.Caption -> item.value.audio.any { it.clip.file.name in originFiles }
                    is ManuscriptRow.Paragraph -> item.parts.any { it.line.clip.file.name in originFiles }
                } }
            if (row >= 0) list.setSelectionFromTop(row + list.headerViewsCount, 0)
            else Toast.makeText(this, R.string.archive_origin_no_text, Toast.LENGTH_LONG).show()
        }
    }

    private fun showActionItems(update: SessionActionItem? = null) {
        val rows = manuscript
        io.execute {
            val outcome = runCatching {
                val store = ActionItemStore(target)
                if (update != null) store.save(update)
                store.list(SessionCommitments.extract(rows))
            }
            ui {
                outcome.onSuccess { ActionItemDialogs(this, ::playSource) { item -> showActionItems(item) }.show(it) }
                    .onFailure { Toast.makeText(this, R.string.action_items_error, Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun playSource(source: ActionSource) {
        player.pauseForNavigation()
        io.execute {
            val clip = catalog?.clips?.firstOrNull { it.file.name == source.file && it.hash == source.hash }
            if (clip == null) ui { onMissingActionAudio() }
            else playVerified(clip, source.offsetMs, ::onMissingActionAudio)
        }
    }

    private fun onMissingActionAudio() {
        status.showStatus(getString(R.string.live_audio_missing), TaskMark.INTERRUPTED)
        Toast.makeText(this, R.string.live_audio_missing, Toast.LENGTH_LONG).show()
    }

    private fun showRecordedWording() {
        val original = captions.map { it.line }
        val words = original.map { line ->
            val seconds = line.start / LiveCaptionSession.RATE
            getString(R.string.caption_timestamp, seconds / 60, seconds % 60) + "　" + line.label(this)
        }
        MaterialAlertDialogBuilder(this).setTitle(R.string.recorded_wording)
            .setItems(words.toTypedArray()) { _, index -> playCaption(original[index]) }
            .setNegativeButton(R.string.close, null).show()
    }

    private fun captionText(caption: SavedCaption): String =
        caption.edited ?: caption.repair?.ifBlank { getString(R.string.gap_no_speech) } ?: caption.line.label(this)

    private fun transcriptExcerpt(rows: List<ManuscriptRow>): String = buildString {
        for (row in rows) {
            val text = when (row) {
                is ManuscriptRow.Paragraph -> row.parts.joinToString("") { it.text }
                is ManuscriptRow.Caption -> if (row.value.line.kind == "sentence" || !row.value.repair.isNullOrBlank())
                    captionText(row.value) else continue
            }.trim()
            if (text.isEmpty()) continue
            if (isNotEmpty()) append(' ')
            val remaining = 384 - length
            if (text.length >= remaining) {
                val end = if (remaining > 0 && text[remaining - 1].isHighSurrogate()) remaining - 1 else remaining
                append(text, 0, end)
                break
            }
            append(text)
        }
    }.replace(Regex("\\s+"), " ")

    private fun readerBack() {
        when {
            closeExcerptOnBack.isEnabled -> rail.dismissPreview()
            closeSearchOnBack.isEnabled -> toggleSearch()
            transcriptPanel?.expanded == true -> transcriptPanel?.close()
            else -> onBackPressedDispatcher.onBackPressed()
        }
    }

    private val railClock by lazy {
        java.text.SimpleDateFormat("HH:mm:ss", resources.configuration.locales[0])
    }
    private val railMinuteClock by lazy {
        java.text.SimpleDateFormat("HH:mm", resources.configuration.locales[0])
    }

    private fun readingPosition(index: Int, precise: Boolean = true): String {
        val clock = if (precise) railClock else railMinuteClock
        fun elapsed(ms: Int): String = if (precise) sourceTime(ms) else getString(R.string.rail_elapsed_minutes, ms / 60_000)
        val row = shown.getOrNull(index)
        val location = when (row) {
            is ManuscriptRow.Caption -> row.value.audio.firstOrNull()?.let { slice ->
                row.value.wall?.let { clock.format(Date(it)) } ?: elapsed((slice.fromUs / 1000).toInt())
            }
            is ManuscriptRow.Paragraph -> row.parts.firstOrNull()?.let { part ->
                val line = part.line
                if (line.clip.hashMismatch) return@let null
                val word = line.displayWords.firstOrNull {
                    it.until > part.sourceOffset && it.from < part.sourceOffset + part.text.length
                }
                val ms = word?.startMs ?: if (part.sourceOffset <= 0) line.speechStart ?: line.start else return@let null
                val wall = line.clip.run?.timeAt(line.clip.file.name, ms.toLong())
                wall?.let { clock.format(Date(it)) } ?: elapsed(ms)
            }
            null -> null
        }
        return location ?: getString(R.string.rail_paragraph, index + 1)
    }

    private fun readingPreview(index: Int): ParagraphExcerpt {
        val row = shown.getOrNull(index) ?: return ParagraphExcerpt("")
        val (speakers, text) = when (row) {
            is ManuscriptRow.Caption -> row.value.speaker to captionText(row.value)
            is ManuscriptRow.Paragraph -> row.parts.map { it.line.speaker }.filter(String::isNotBlank).distinct()
                .joinToString(" · ") to row.parts.joinToString("") { it.text }
        }
        return ParagraphExcerpt.from(text, speakers)
    }

    private fun toggleSearch() {
        val open = search.visibility != View.VISIBLE
        closeSearchOnBack.isEnabled = open
        search.visibility = if (open) View.VISIBLE else View.GONE
        val ime = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        if (open) {
            beforeSearchKey = shown.getOrNull(firstManuscriptPosition)?.let(::readingKey)
            beforeSearchTop = list.getChildAt(0)?.top ?: 0
            search.requestFocus()
            ime.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        } else {
            ime.hideSoftInputFromWindow(search.windowToken, 0)
            restoreKey = beforeSearchKey
            restoreTop = beforeSearchTop
            beforeSearchKey = null
            search.setText("")
            list.requestFocus()
        }
    }

    private fun bindLegend() {
        legend.bind(speakerEntries, activeSpeaker, { id ->
            activeSpeaker = id
            bindLegend()
            pauseFollowing()
            filter()
            list.setSelection(0)
        }, { id -> rename(sessionSpeakers.method(), id) })
    }

    private fun readingKey(row: ManuscriptRow): String = when (row) {
        is ManuscriptRow.Caption -> "caption/${row.value.line.start}/${row.value.line.end}"
        is ManuscriptRow.Paragraph -> row.parts.first().let { "${it.line.clip.hash}/${it.line.start}/${it.sourceOffset}" }
    }

    private fun filter() {
        rail.dismissPreview()
        val term = search.text.toString().trim()
        shown = manuscript.filterIndexed { index, item ->
            (activeSpeaker == null || activeSpeaker in rowVoices[index]) && (term.isEmpty() || when (item) {
                is ManuscriptRow.Caption -> captionText(item.value).contains(term, true) || item.value.speaker.contains(term, true)
                is ManuscriptRow.Paragraph -> item.parts.any { it.text.contains(term, true) || it.line.speaker.contains(term, true) }
            })
        }
        noMatches.visibility = if (manuscript.isNotEmpty() && shown.isEmpty()) View.VISIBLE else View.GONE
        playbackReading = PlaybackReading(shown)
        updatePlayerMode()
        cue = player.preparedFile?.let { playbackReading.at(it, playingHash, player.currentOffset) }
        adapter.notifyDataSetChanged()
        restoreKey?.let { key ->
            val index = shown.indexOfFirst { readingKey(it) == key }
            if (index >= 0) { list.setSelectionFromTop(index + list.headerViewsCount, restoreTop); restoreKey = null }
            else if (ready) restoreKey = null
        }
        rail.update(shown.size, firstManuscriptPosition)
    }
    private fun chooseWindow(lines: List<TranscriptLine>, editing: Boolean) {
        fun open(line: TranscriptLine) = if (editing) editOrReview(line) else play(line)
        val hit = touched
        touched = null
        if (hit != null && hit in lines) { open(hit); return }
        if (lines.size == 1) { open(lines.first()); return }
        if (!editing) { open(lines.firstOrNull { search.text.isNotBlank() && it.text.contains(search.text, true) } ?: lines.first()); return }
        MaterialAlertDialogBuilder(this).setTitle("选择要校订的原文")
            .setItems(lines.map { time(it) + "　" + it.text }.toTypedArray()) { _, i -> editOrReview(lines[i]) }.show()
    }
    private fun controls() {
        val entries = TranscriptionQueue.entries(this)
        val queue = entries.filter { it.pending }
        val matching = entries.filter { it.covers(target.path, watchRun) && it.matches(choice) }
        val task = matching.firstOrNull { it.pending }
        val recent = task ?: matching.lastOrNull()
        val label = recent?.let { transcriptionLabel(it) }
        val mine = task != null
        val admitted = TranscriptionQueue.plan(this, queue)
        val waiting = task != null && task.state == TaskState.QUEUED && task !in admitted
        val complete = pages.isNotEmpty() && pages.values.all { it.complete }
        originalCaptions.isVisible = captions.isNotEmpty()
        modelAction.title = getString(R.string.transcript_model_choice, choice.displayName(this))
        modelAction.isEnabled = !mine && !importing && !repairing
        action.text = when {
            waiting -> getString(R.string.batch_prioritize)
            mine -> getString(R.string.batch_pause_session)
            complete -> getString(R.string.run_transcription_complete)
            watchRun != null -> getString(R.string.transcribe_watch_run)
            queue.isNotEmpty() -> getString(R.string.batch_start_priority)
            target.isDirectory -> getString(R.string.improve_transcript)
            else -> "开始／继续本段转写"
        }
        action.isEnabled = !repairing && !importing && (mine || (ready && pages.isNotEmpty() && !complete))
        val offer = transcriptPanel?.expanded != true && (watchRun != null || manuscript.isEmpty())
        action.visibility = if (mine || (offer && ready && action.isEnabled)) View.VISIBLE else View.GONE
        action.setIconResource(when {
            waiting -> 0
            mine -> R.drawable.ic_pause
            else -> R.drawable.ic_transcript
        })
        transcribeMenu.isVisible = action.visibility != View.VISIBLE && action.isEnabled
        transcribeMenu.title = action.text
        val last = OfflineTranscriptionJob.status(this, task?.statusScope ?: transcriptionScope(target.path, watchRun), choice)
        val detail = when {
            task?.state == TaskState.WAIT_AUDIO -> getString(R.string.run_wait_remaining)
            task?.state == TaskState.WAIT_MODEL -> getString(R.string.live_model_missing)
            waiting -> getString(R.string.batch_position, queue.filterNot { it in admitted }.indexOf(task) + 1)
            task != null && !OfflineTranscriptionJob.running(task.token) -> getString(if (task.charging) R.string.batch_wait_charger else R.string.batch_scheduled)
            task != null -> getString(R.string.batch_running)
            recent?.state == TaskState.PAUSED -> getString(R.string.task_paused)
            recent?.state == TaskState.FAILED -> last.ifBlank { getString(R.string.task_failed) }
            recent?.state == TaskState.COMPLETE || last.isEmpty() -> ""
            last.startsWith("正在转写") || last == "等待系统调度" || last.startsWith("系统暂缓") -> getString(R.string.task_interrupted)
            else -> "上次任务 · $last"
        }
        val progress = when {
            missingRunTimeline -> getString(R.string.watch_run_wait_timeline)
            !ready -> "正在读取录音…"
            repairing -> getString(R.string.gap_repairing)
            pages.isEmpty() -> getString(R.string.reader_wait_audio)
            watchRun != null && complete && pages.size < expectedWatchClips -> getString(R.string.run_wait_remaining)
            target.isDirectory && (mine || (watchRun != null && !complete && pages.values.any { it.complete })) ->
                getString(R.string.reader_progress, pages.values.count { it.complete }, maxOf(pages.size, expectedWatchClips))
            manuscript.isEmpty() -> getString(if (complete) R.string.reader_no_speech else R.string.reader_no_transcript)
            else -> null
        }
        val text = listOfNotNull(detail.takeIf { it.isNotEmpty() && (!complete || mine) },
            pages.values.firstNotNullOfOrNull { it.error }?.let { "读取失败 · $it" },
            getString(R.string.live_read_error).takeIf { captionReadFailed }, progress).joinToString("\n")
        status.showStatus(text, when {
            captionReadFailed || pages.values.any { it.error != null } -> TaskMark.INTERRUPTED
            missingRunTimeline -> TaskMark.PAUSED
            !ready || repairing -> TaskMark.PREPARING
            mine -> label?.mark
            pages.isEmpty() || (watchRun != null && complete && pages.size < expectedWatchClips) -> TaskMark.PAUSED
            complete -> TaskMark.COMPLETE
            recent?.state == TaskState.COMPLETE -> null
            else -> label?.mark
        })
    }
    private val backends by lazy { AndroidInference.capabilities(this) }

    private fun selectModel() {
        val processors = AsrProcessor.entries.filter { it.candidates(backends).isNotEmpty() }
        val families = AsrFamily.entries.filter { it == AsrFamily.SENSE || processors.isNotEmpty() }
        val labels = families.map {
            val state = when {
                it.installed(this) -> R.string.asr_ready
                it.directory(this).exists() -> R.string.asr_repair
                else -> R.string.asr_not_installed
            }
            "${it.displayName(this)} · ${getString(state)}"
        }
        MaterialAlertDialogBuilder(this).setTitle(R.string.asr_title)
            .setNeutralButton(R.string.asr_reimport) { _, _ ->
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 3)
            }
            .setSingleChoiceItems(labels.toTypedArray(), families.indexOf(choice.family)) { dialog, index ->
                dialog.dismiss()
                val family = families[index]
                if (family == AsrFamily.SENSE) changeModel(AsrChoice.legacy)
                else {
                    MaterialAlertDialogBuilder(this).setTitle("${family.displayName(this)} · 推理处理器")
                        .setSingleChoiceItems(processors.map { if (it == AsrProcessor.AUTO) getString(R.string.asr_auto_backend) else it.label }.toTypedArray(), processors.indexOf(choice.processor)) { selector, which ->
                            selector.dismiss()
                            changeModel(AsrChoice(family, processors[which]))
                        }.setNegativeButton("取消", null).show()
                }
            }.setNegativeButton("取消", null).show()
    }
    private fun changeModel(selected: AsrChoice) {
        if (choice == selected) return
        discoverVersion = false
        choice = selected
        observeReview()
        modelSettings.edit().apply {
            if (choice.family == AsrFamily.YOUDAO) remove("selected").putString("selected_v2", choice.key)
            else remove("selected_v2").putString("selected", choice.key)
        }.apply()
        pages.clear()
        ready = false
        actionItemsMenu?.isEnabled = false
        rebuild()
        controls()
        load()
    }
    private fun onTranscriptionAction() {
        try {
            val queue = TranscriptionQueue.tasks(this)
            val task = queue.firstOrNull { it.covers(target.path, watchRun) && it.matches(choice) }
            if (task != null && (task.state != TaskState.QUEUED || task in TranscriptionQueue.plan(this, queue))) TranscriptionQueue.remove(this, task.token)
            else if (choice.family.installed(this)) OfflineTranscriptionJob.start(this, target, choice, watchRun)
            else startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 1)
        } catch (e: Exception) { status.showStatus(e.localizedMessage, TaskMark.INTERRUPTED) }
    }
    @Deprecated("Uses platform document picker")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == 2 && result == RESULT_OK) {
            val uri = data?.data ?: return
            io.execute {
                val outcome = runCatching { TranscriptModel.BASE.install(this, uri) }
                ui { outcome.onSuccess { reviewMenu() }.onFailure { reviewStatus.text = it.localizedMessage; reviewStatus.visibility = View.VISIBLE } }
            }
            return
        }
        if (request != 1 && request != 3) return
        if (result != RESULT_OK) { pendingGap = null; return }
        val tree = data?.data ?: return
        importing = true
        controls()
        io.execute {
            val outcome = runCatching { choice.family.install(this, tree) }
            ui {
                importing = false
                val gap = pendingGap
                pendingGap = null
                controls()
                outcome.onSuccess {
                    if (request == 3) {
                        Toast.makeText(this, R.string.asr_ready, Toast.LENGTH_SHORT).show()
                    } else if (gap == null) {
                        runCatching { OfflineTranscriptionJob.start(this, target, choice, watchRun) }
                            .onFailure { status.showStatus(it.localizedMessage, TaskMark.INTERRUPTED) }
                    }
                    else captions.find { CaptionNotes.key(it.line) == gap }?.let(::repairGap)
                }.onFailure { status.showStatus(it.localizedMessage, TaskMark.INTERRUPTED) }
            }
        }
    }

    private fun editCaption(caption: SavedCaption) {
        val input = EditText(this).apply { setText(captionText(caption)) }
        fun save(text: String?) = io.execute {
            val result = runCatching {
                CaptionNotes(target).update(caption.line, "edit", text)
                RecordingOverviewWorker.enqueue(this, target, choice, run = watchRun, afterEdit = true)
            }
            ui { result.onSuccess { load() }.onFailure { status.showStatus(it.localizedMessage, TaskMark.INTERRUPTED) } }
        }
        MaterialAlertDialogBuilder(this).setTitle(R.string.edit_caption)
            .setMessage(caption.repair ?: caption.line.text).setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ -> save(input.text.toString()) }
            .setNeutralButton(R.string.undo_caption_edit) { _, _ -> save(null) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun gapMenu(caption: SavedCaption) {
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.live_gap)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.review_listen) { _, _ -> playCaption(caption.line) }
        if (caption.audio.isNotEmpty() && caption.line.end > caption.line.start && !repairing) {
            dialog.setPositiveButton(R.string.fill_gap) { _, _ ->
                if (!choice.family.installed(this)) {
                    pendingGap = CaptionNotes.key(caption.line)
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 1)
                } else repairGap(caption)
            }
        } else if (caption.audio.isEmpty()) dialog.setMessage(R.string.live_audio_missing)
        dialog.show()
    }

    private fun repairGap(caption: SavedCaption) {
        if (repairing || caption.audio.isEmpty()) return
        val selected = choice
        repairing = true
        controls()
        repairWorker.execute {
            val result = runCatching {
                val text = repairCaptionGap(this, selected, caption.audio)
                CaptionNotes(target).update(caption.line, captionRepairKey(caption.audio), text)
                RecordingOverviewWorker.enqueue(this, target, selected, run = watchRun, afterEdit = true)
            }
            ui {
                repairing = false
                controls()
                result.onSuccess { load() }.onFailure { status.showStatus(getString(R.string.fill_gap_failed, it.localizedMessage), TaskMark.INTERRUPTED) }
            }
        }
    }

    private fun playCaption(line: LiveLine) {
        selectedHealthLine = null
        selectedHealthCaption = line
        adapter.notifyDataSetChanged()
        io.execute {
            val run = catalog?.runs?.singleOrNull()
            val audio = run?.locateFrame(line.start * run.rate / LiveCaptionSession.RATE) as? MarkPosition.Audio
            val clip = catalog?.clips?.firstOrNull { it.file.name == audio?.file && it.hash == audio.hash }
            if (audio != null && clip != null) playVerified(clip, audio.offsetMs)
            else ui { status.showStatus(getString(R.string.live_audio_missing), TaskMark.INTERRUPTED) }
        }
    }

    private fun play(line: TranscriptLine) {
        selectedHealthCaption = null
        selectedHealthLine = line
        adapter.notifyDataSetChanged()
        io.execute { playVerified(line.clip, line.start) }
    }

    private fun playVerified(clip: SessionClip, offset: Int, missing: () -> Unit = { status.showStatus("原音缺失或校验失败，请重新同步", TaskMark.INTERRUPTED) }) {
        val valid = runCatching { !clip.hashMismatch && clip.file.sha256() == clip.hash }.getOrDefault(false)
        ui {
            if (valid) {
                playingHash = clip.hash
                followPlayback = true
                if (recording == null) player.play(clip.file, offset, clip.span, "这段原话")
                else if (!player.playFrom(clip.file, offset)) missing()
            } else missing()
        }
    }
    private fun speakerMenu() {
        val methods = SpeakerMethod.entries
        val options = arrayOf(getString(if (speakerRunning) R.string.speaker_pause else R.string.speaker_run),
            getString(if (sessionSpeakers.automatic) R.string.speaker_auto_off else R.string.speaker_auto_on),
            getString(R.string.speaker_engine), getString(R.string.speaker_manage))
        fun manage() {
            player.pauseForNavigation()
            startActivity(Intent(this, SpeakerActivity::class.java).putExtra("directory", sessionSpeakers.directory.path).putExtra("watchRun", watchRun))
        }
        MaterialAlertDialogBuilder(this).setTitle(R.string.speaker_menu).setItems(options) { _, i ->
            when (i) {
                0 -> if (speakerRunning) sessionSpeakers.stop() else if (sessionSpeakers.method().directory(this).isDirectory)
                    sessionSpeakers.start() else manage()
                1 -> {
                    sessionSpeakers.automatic = !sessionSpeakers.automatic
                    if (sessionSpeakers.automatic) {
                        if (sessionSpeakers.method().directory(this).isDirectory) sessionSpeakers.start() else manage()
                    }
                }
                2 -> if (!speakerRunning) MaterialAlertDialogBuilder(this).setTitle(R.string.speaker_engine)
                    .setSingleChoiceItems(methods.map { it.modelId }.toTypedArray(), methods.indexOf(sessionSpeakers.method())) { d, which ->
                        activeSpeaker = null
                        sessionSpeakers.select(methods[which])
                        d.dismiss()
                        load()
                    }.show() else Toast.makeText(this, R.string.speaker_pause_first, Toast.LENGTH_SHORT).show()
                else -> manage()
            }
        }.show()
    }

    private fun rename(method: SpeakerMethod, id: Int) {
        val input = EditText(this).apply { setSingleLine(); setText(speakerNames.optString(id.toString())) }
        MaterialAlertDialogBuilder(this).setTitle(R.string.speaker_name).setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text.toString()
                io.execute {
                    val result = runCatching { SpeakerStore(this, sessionSpeakers.directory, method, watchRun).rename(id, name) }
                    ui { result.onSuccess { load() }.onFailure { status.showStatus(it.localizedMessage, TaskMark.INTERRUPTED) } }
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun observeReview() {
        reviewJobs?.removeObservers(this)
        reviewJobs = WorkManager.getInstance(this).getWorkInfosForUniqueWorkLiveData(TranscriptReviewWorker.name(target, choice, watchRun))
        reviewJobs?.observe(this) { jobs ->
            val work = jobs.firstOrNull { !it.state.isFinished }
            reviewStatus.text = when {
                work != null -> getString(R.string.review_progress, work.progress.getInt("done", 0), work.progress.getInt("total", 0))
                jobs.firstOrNull()?.state == WorkInfo.State.SUCCEEDED ->
                    getString(if (jobs.first().outputData.getBoolean("termsOnly", false)) R.string.review_terms_done else R.string.review_done)
                else -> jobs.firstOrNull()?.outputData?.getString("error")
            }
            reviewStatus.visibility = if (reviewStatus.text.isNullOrBlank()) View.GONE else View.VISIBLE
            if (work == null && jobs.isNotEmpty() && visible) load()
        }
    }

    private fun editGlossary() {
        val prefs = getSharedPreferences("confirmed-transcript-terms", MODE_PRIVATE)
        val key = scopedKey(sessionSpeakers.directory.path, watchRun)
        val before = prefs.getStringSet(key, emptySet()).orEmpty().toSet()
        val input = EditText(this).apply { setText(before.sorted().joinToString("\n")); minLines = 2 }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.review_glossary).setMessage(R.string.review_terms_hint).setView(input)
            .setPositiveButton(android.R.string.ok, null).setNegativeButton(android.R.string.cancel, null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val terms = input.text.lines().map(String::trim).filter(String::isNotEmpty).toSet()
                if (terms.any { dev.koememo.phone.transcription.domain.SessionTerm.parse(it) == null }) {
                    input.error = getString(R.string.review_terms_invalid)
                    return@setOnClickListener
                }
                synchronized(termLock) {
                    val latest = prefs.getStringSet(key, emptySet()).orEmpty()
                    prefs.edit().putStringSet(key, (latest - (before - terms)) + terms).apply()
                }
                if (terms != before) {
                    TranscriptReviewWorker.start(this, target, choice, contextual = true, automatic = true,
                        policy = androidx.work.ExistingWorkPolicy.REPLACE, run = watchRun)
                }
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun reviewMenu() {
        val options = listOf<Pair<Int, () -> Unit>>(
            R.string.review_auto_now to { startReview(contextual = true, automatic = true) },
            R.string.review_changes to ::showSuggestions,
            R.string.review_cancel to { WorkManager.getInstance(this).cancelUniqueWork(TranscriptReviewWorker.name(target, choice, watchRun)); Unit },
            (if (TranscriptReviewWorker.enabled(this)) R.string.review_auto_disable else R.string.review_auto_enable) to {
                PhoneExperiments.prefs(this).edit().putBoolean("auto_review", !TranscriptReviewWorker.enabled(this)).apply()
            },
            R.string.review_context to { startReview(contextual = true) },
            R.string.review_single to { startReview(contextual = false) },
            R.string.review_glossary to ::editGlossary
        )
        MaterialAlertDialogBuilder(this).setTitle(R.string.review_menu)
            .setItems(options.map { getString(it.first) }.toTypedArray()) { _, which -> options[which].second() }.show()
    }

    private fun startReview(contextual: Boolean, automatic: Boolean = false) {
        if (TranscriptModel.BASE.file(this).isFile) {
            TranscriptReviewWorker.start(this, target, choice, contextual, automatic, run = watchRun)
        } else MaterialAlertDialogBuilder(this).setMessage(R.string.review_import)
            .setPositiveButton(android.R.string.ok) { _, _ -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 2) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showSuggestions() {
        val pending = pages.values.flatMap { it.lines }.filter { it.edit == null && it.changes.isNotEmpty() }
        if (pending.isEmpty()) Toast.makeText(this, R.string.review_empty, Toast.LENGTH_SHORT).show()
        else MaterialAlertDialogBuilder(this).setTitle(R.string.review_changes)
            .setItems(pending.map { time(it) + "　" + it.original }.toTypedArray()) { _, n -> editOrReview(pending[n]) }.show()
    }

    private fun editOrReview(line: TranscriptLine) {
        if (line.edit != null || line.changes.isEmpty()) { edit(line); return }
        val selected = choice
        val options = line.changes.map {
            val label = when {
                it.accepted -> R.string.review_undo
                it.after.length >= 2 -> R.string.review_accept
                else -> R.string.review_accept_only
            }
            getString(label, it.before, it.after)
        } +
            listOf(getString(R.string.review_edit), getString(R.string.review_listen))
        MaterialAlertDialogBuilder(this).setTitle(R.string.review_changes)
            .setItems(options.toTypedArray()) { _, i ->
                if (i == line.changes.size) edit(line)
                else if (i > line.changes.size) play(line)
                else {
                    val pair = line.changes[i]
                    io.execute {
                        val result = runCatching {
                            LocalTranscription(this, line.clip, selected).decide(line.start, line.original, pair, !pair.accepted)
                            if (!pair.accepted && pair.after.length >= 2) {
                                val prefs = getSharedPreferences("confirmed-transcript-terms", MODE_PRIVATE)
                                val key = scopedKey(sessionSpeakers.directory.path, watchRun)
                                synchronized(termLock) {
                                    prefs.edit().putStringSet(key, prefs.getStringSet(key, emptySet()).orEmpty() + pair.after).apply()
                                }
                            }
                            TranscriptReviewWorker.afterEdit(this, target, selected, watchRun)
                        }
                        ui { result.onSuccess { load(line.clip.file) }.onFailure { status.showStatus(it.localizedMessage, TaskMark.INTERRUPTED) } }
                    }
                }
            }.show()
    }

    private fun edit(line: TranscriptLine) {
        val selectedModel = choice
        val input = EditText(this).apply { setText(line.text) }
        fun save(replacement: String?) {
            io.execute {
                val outcome = runCatching {
                    LocalTranscription(this, line.clip, selectedModel).correct(line.start, replacement, line.original, line.end)
                    TranscriptReviewWorker.afterEdit(this, target, selectedModel, watchRun)
                }
                ui { outcome.onSuccess { load(line.clip.file) }.onFailure { status.showStatus("保存校订失败 · ${it.localizedMessage}", TaskMark.INTERRUPTED) } }
            }
        }
        MaterialAlertDialogBuilder(this).setTitle("校订文字").setMessage("识别原文　" + line.original).setView(input)
            .setPositiveButton("保存") { _, _ -> save(input.text.toString()) }
            .setNeutralButton("恢复识别原文") { _, _ -> save(null) }.setNegativeButton("取消", null).show()
    }

    private val speakerTints by lazy { resources.phoneColors(R.array.transcript_speaker_tints) }
    private val speakerSwatches by lazy { resources.phoneColors(R.array.transcript_speaker_swatches) }

    private fun android.text.SpannableStringBuilder.highlight(row: View, from: Int, until: Int, id: Int?) {
        if (id == null || id <= 0) return
        var a = from
        var b = until
        while (a < b && this[a].isWhitespace()) a++
        while (b > a && this[b - 1].isWhitespace()) b--
        if (a < b) setSpan(android.text.style.BackgroundColorSpan(speakerTints[(id - 1) % speakerTints.size]), a, b,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun android.text.SpannableStringBuilder.highlightSentences(row: View, from: Int, until: Int, id: Int?) {
        if (id == null) return
        var start = from
        for (end in sentenceEnds(subSequence(from, until).toString())) {
            highlight(row, start, from + end, id)
            start = from + end
        }
    }

    private fun pauseFollowing() {
        if (player.preparedFile != null) {
            followPlayback = false
            resumeReading.visibility = View.VISIBLE
        }
    }

    private fun followRow(position: Int, jump: Boolean = false) {
        if (transcriptPanel?.expanded == false) return
        if (!followPlayback || search.text.isNotEmpty()) return
        val exploring = getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        if (exploring && !jump) return
        val view = list.getChildAt(position - firstManuscriptPosition)
        val label = if (view is CaptionRow) view.words else view as? TextView
        val layout = label?.layout
        val localY = if (layout == null) 0 else {
            val index = (cue?.from ?: 0).coerceIn(0, layout.text.length)
            (if (view is CaptionRow) label.top else 0) + label.totalPaddingTop + layout.getLineTop(layout.getLineForOffset(index))
        }
        if (!jump && view != null && view.top + localY in 0..(list.height - (label?.lineHeight ?: 0))) return
        val top = list.height / 4 - localY
        if (jump || exploring || appearance.reduced || !ValueAnimator.areAnimatorsEnabled() ||
            position !in firstManuscriptPosition - 1..(list.lastVisiblePosition - list.headerViewsCount) + 1)
            list.setSelectionFromTop(position + list.headerViewsCount, top)
        else list.smoothScrollToPositionFromTop(position + list.headerViewsCount, top, 180)
    }

    private fun playbackPosition(file: File?, ms: Int): Long? {
        if (file != null && recording != null) playingHash = trackHashes[file].orEmpty()
        val active = file?.let { playbackReading.at(it, playingHash, ms) }
        val previous = cue
        if (active != previous) {
            cue = active
            for (index in listOfNotNull(previous?.row, active?.row).distinct()) {
                list.getChildAt(index - firstManuscriptPosition)?.let { markPlayback(it, index) }
            }
            if (active != null) followRow(active.row)
        }
        if (file == null) resumeReading.visibility = View.GONE
        return file?.let { playbackReading.nextChangeMs(it, playingHash, ms) }
    }

    private class SoundingText(private val color: Int) : android.text.style.CharacterStyle() {
        override fun updateDrawState(paint: android.text.TextPaint) { paint.color = color; paint.isUnderlineText = true }
    }

    private fun markPlayback(view: View, position: Int) {
        val label = if (view is CaptionRow) view.words else view as? TextView ?: return
        val body = label.text as? android.text.Spannable ?: return
        body.getSpans(0, body.length, SoundingText::class.java).forEach(body::removeSpan)
        val active = cue?.takeIf { it.row == position } ?: return
        val end = minOf(active.until, body.length)
        if (active.from < end) body.setSpan(SoundingText(MaterialColors.getColor(label, androidx.appcompat.R.attr.colorPrimary)),
            active.from, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private inner class Lines : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (shown[position] is ManuscriptRow.Caption) 1 else 0
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = shown[position]
            if (item is ManuscriptRow.Caption) {
                val row = convertView as? CaptionRow ?: CaptionRow(this@TranscriptActivity)
                val caption = item.value
                val stamp = readingPosition(position)
                row.time.visibility = View.GONE
                row.contentDescription = listOf(caption.speaker, stamp, captionText(caption)).filter(String::isNotBlank).joinToString(" · ")
                row.words.setText(android.text.SpannableStringBuilder(captionText(caption)).apply {
                    if (caption.line.kind == "sentence" || !caption.repair.isNullOrBlank())
                        highlightSentences(row, 0, length, caption.speakerId)
                }, TextView.BufferType.SPANNABLE)
                val health = if (selectedHealthCaption == caption.line) healthPanel?.pulseFor(caption.audio) else null
                row.sensorSummary.text = health
                row.sensorSummary.visibility = if (health == null) View.GONE else View.VISIBLE
                if (health != null) row.contentDescription = "${row.contentDescription} · $health"
                markPlayback(row, position)
                return row
            }
            val row = convertView as? CaptionRow ?: CaptionRow(this@TranscriptActivity)
            row.animate().cancel()
            row.alpha = 1f
            val paragraph = (item as ManuscriptRow.Paragraph).parts
            val labels = paragraph.map { it.line.speaker }.distinct()
            val voices = paragraph.flatMap { it.line.speakers }.distinct()
            val speakerLabel = if (labels.size == 1 || voices.isEmpty()) labels.joinToString(" / ")
                else voices.joinToString("  ") { id -> "● " + SpeakerStore.display(id, speakerNames) }
            val badge = if (paragraph.any { (line, _) ->
                line.edit == null && line.changes.any { it.accepted && it.automatic }
            }) getString(R.string.review_auto_badge) else ""
            val body = StringBuilder()
            val offsets = mutableListOf<Int>()
            for (part in paragraph) {
                offsets.add(body.length)
                body.append(part.text)
            }
            val styledBody = android.text.SpannableStringBuilder(body).apply {
                paragraph.forEachIndexed { i, part ->
                    val from = offsets[i]
                    val to = from + part.text.length
                    if (from < to) setSpan(part.line, from, to, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    val words = part.line.displayWords
                    if (words.isEmpty()) highlightSentences(row, from, to, part.line.intervalSpeakerId)
                    for (word in words) {
                        val a = maxOf(from, from + word.from - part.sourceOffset)
                        val b = minOf(to, from + word.until - part.sourceOffset)
                        if (a < b) highlight(row, a, b, word.speaker)
                    }
                }
            }
            val selected = paragraph.firstOrNull { it.line == selectedHealthLine }?.line
            val context = listOfNotNull(selected?.sensorWindow?.description(this@TranscriptActivity), selected?.let {
                healthPanel?.pulseFor(listOf(CaptionAudio(it.clip, it.start * 1000L, it.end * 1000L)))
            }).joinToString(" · ")
            row.time.text = badge
            row.time.visibility = if (badge.isEmpty()) View.GONE else View.VISIBLE
            row.contentDescription = listOf(speakerLabel, readingPosition(position), badge, body.toString(), context).filter(String::isNotBlank).joinToString(" · ")
            row.words.setText(styledBody, TextView.BufferType.SPANNABLE)
            row.sensorSummary.text = context
            row.sensorSummary.visibility = if (context.isBlank()) View.GONE else View.VISIBLE
            markPlayback(row, position)
            val last = paragraph.last()
            if (last.line === animate && visible && ((shown.getOrNull(position + 1) as? ManuscriptRow.Paragraph)?.parts?.firstOrNull()?.line !== last.line)) {
                animate = null
                if (cue?.row != position && !appearance.reduced && ValueAnimator.areAnimatorsEnabled() && !getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled) {
                    row.alpha = 0.82f
                    row.animate().alpha(1f).setDuration(160).start()
                }
            }
            return row
        }
    }
    private companion object { val termLock = Any() }
    private fun ui(block: () -> Unit) = runOnUiThread { if (!isDestroyed && !isFinishing) block() }
}
