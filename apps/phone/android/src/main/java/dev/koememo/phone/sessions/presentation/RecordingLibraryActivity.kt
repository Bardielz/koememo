package dev.koememo.phone.sessions.presentation

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.koememo.phone.transcription.infrastructure.LiveModelDownload
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.content.res.ColorStateList
import dev.koememo.phone.LibraryActivity
import dev.koememo.phone.PhoneRecordingService
import dev.koememo.phone.R
import dev.koememo.phone.transcription.presentation.pickTranscriptionBatch
import dev.koememo.phone.transcription.presentation.showTranscriptionQueue
import dev.koememo.phone.transcription.infrastructure.offline.TranscriptionQueue
import dev.koememo.phone.SyncService
import dev.koememo.phone.TranscriptionActivity
import dev.koememo.phone.bootstrap.PhoneInference
import dev.koememo.phone.playback.infrastructure.loadSessionPlayback
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.presentation.action
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.navigationBar
import dev.koememo.phone.recording.infrastructure.RecordingLiveNotification
import dev.koememo.phone.recording.infrastructure.PhoneCaptureService
import dev.koememo.phone.recording.infrastructure.PhoneMicrophone
import dev.koememo.phone.recording.infrastructure.inputLabel
import dev.koememo.phone.sessions.infrastructure.watchRecordingListing
import dev.koememo.phone.sessions.infrastructure.WatchRecordingIndex
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.sessions.infrastructure.alignedSources
import dev.koememo.phone.sessions.infrastructure.directoryTimeline
import dev.koememo.phone.sessions.infrastructure.isAudioSegment
import dev.koememo.phone.sessions.domain.PHONE_SOURCE
import dev.koememo.phone.sessions.domain.isPhoneSession
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.sessions.infrastructure.localSegments
import dev.koememo.phone.settings.presentation.showExperiments
import dev.koememo.phone.sync.infrastructure.RecordingSyncService
import dev.koememo.phone.sync.infrastructure.SyncCatalogFile
import dev.koememo.phone.transcription.application.InferenceCapability
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.phone.transcription.infrastructure.LiveAsrEngine
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.AsrFamily
import dev.koememo.phone.transcription.infrastructure.CaptionJournal
import dev.koememo.phone.transcription.infrastructure.lab.RecordingOverviewWorker
import dev.koememo.phone.transcription.infrastructure.LiveModel
import dev.koememo.phone.transcription.infrastructure.LiveTranscription
import dev.koememo.phone.transcription.infrastructure.offline.importModel
import dev.koememo.phone.transcription.presentation.LiveCaptionPreview
import dev.koememo.phone.transcription.presentation.LiveRecordingDock
import dev.koememo.sync.ContextWindow
import dev.koememo.sync.MarkPosition
import dev.koememo.sync.PlaybackSpan
import dev.koememo.sync.RunTimeline
import dev.koememo.sync.TimelineJournal
import dev.koememo.sync.sha256
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

abstract class RecordingLibraryActivity : AppCompatActivity() {
    private val recordingIndex = WatchRecordingIndex()
    private val runId get() = intent.getStringExtra("watchRun")
    private val refreshHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var waitingForRunAudio = false
    private var refreshPending = false
    private val refreshAfterTransfer = Runnable {
        refreshPending = false
        refresh()
    }
    private val root get() = File(filesDir, "audio")
    private val captureState by lazy { getSharedPreferences(PhoneCaptureService.STATE, MODE_PRIVATE) }
    private lateinit var recordAction: MaterialButton
    private lateinit var recordStatus: TextView
    private lateinit var openSaved: MenuItem
    private lateinit var liveSwitch: MaterialButton
    private var importingLiveModel = false
    private var download: WorkInfo? = null
    private val captureListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (directory == null) {
            renderCapture()
            if (key == "active" && !PhoneCaptureService.running) refresh()
        }
    }
    private val syncState by lazy { getSharedPreferences("sync_state", MODE_PRIVATE) }
    private val syncListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (directory == null) renderSync()
        if (key == "active" && !RecordingSyncService.running) refresh()
    }
    private val io = Executors.newSingleThreadExecutor()
    private var directory: File? = null
    private val overview get() = directory != null && !intent.getBooleanExtra("files", false)
    private var restoreFile: File? = null
    private var restoreMs = 0
    private var generation = 0
    private var playRequest = 0
    private var returningFromSession = false
    private var all = emptyList<BrowserRow>()
    private var shown = emptyList<BrowserRow>()
    private var hashes = emptyMap<String, String>()
    private var spans = emptyMap<String, PlaybackSpan>()
    private var orderByGroup = false
    private var source = SessionSource.ALL
    private val dates by lazy { SessionDates(this) }
    private val recordingNames by lazy { RecordingNames(this) }
    private var updateOverview: (() -> Unit)? = null
    private val overviewListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (directory == null) {
            refreshHandler.removeCallbacks(refreshAfterTransfer)
            refreshHandler.postDelayed(refreshAfterTransfer, 250)
        } else updateOverview?.invoke()
    }
    private var capturePanel: LiveRecordingDock? = null
    private var keyboardShown = false
    private var captionPreview: LiveCaptionPreview? = null
    private var loadedDirectoryStamp: Long? = null
    private var exporting: File? = null
    private var anchorPath: String? = null
    private var anchorTop = 0
    private var recentWatchAction: MaterialButton? = null
    private var recentWatchRow: BrowserRow? = null
    private lateinit var status: TextView
    private lateinit var heading: TextView
    private lateinit var syncAction: MenuItem
    private lateinit var pausePending: MenuItem
    private lateinit var search: SearchView
    private lateinit var player: RecordingPlayer
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private var searchAction: MenuItem? = null
    private var clearFilters: View? = null
    private val adapter = Rows()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        intent.getStringExtra("segments")?.let {
            val dir = File(it).canonicalFile
            if (dir == root.canonicalFile || !dir.toPath().startsWith(root.canonicalFile.toPath()) || !dir.isDirectory) { finish(); return }
            directory = dir
        }
        RecordingSyncService.libraryChanged.observe(this) {
            if (!refreshPending && (directory == null || waitingForRunAudio)) {
                refreshPending = true
                refreshHandler.postDelayed(refreshAfterTransfer, 750)
            }
        }
        exporting = state?.getString("exportFile")?.let(::File)
        anchorPath = state?.getString("anchor")
        anchorTop = state?.getInt("top") ?: 0
        orderByGroup = state?.getBoolean("orderByGroup") ?: false
        source = SessionSource.entries.firstOrNull { it.name == state?.getString("source") } ?: SessionSource.ALL
        returningFromSession = state?.getBoolean("returningFromSession") ?: false

        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isFocusableInTouchMode = true }
        layout.setOnApplyWindowInsetsListener { view, insets ->
            val safe = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            keyboardShown = insets.isVisible(android.view.WindowInsets.Type.ime())
            updateCaptureDock()
            insets
        }
        val dir = directory
        val toolbar = navigationBar(if (dir == null) getString(R.string.library) else if (overview) getString(R.string.recording) else getString(R.string.audio_files), dir != null)
        if (dir == null) {
            toolbar.setContentInsetsRelative(toolbar.dp(16), toolbar.dp(4))
            toolbar.titleMarginStart = 0
        }
        layout.addView(toolbar)
        if (dir != null) {
            val date = intent.getStringExtra("watchRunTitle") ?: sessionTitle(dir, resources.configuration.locales[0])
            toolbar.subtitle = if (overview) date else recordingNames.get(dir, runId) ?: date
        }
        if (overview && dir != null) {
            fun setRecordingTitle() {
                toolbar.title = recordingNames.get(dir, runId) ?: intent.getStringExtra("recordingTime")?.let {
                    getString(R.string.recording_at, it)
                } ?: getString(if (dir.isPhoneSession())
                    R.string.phone_recording_title else R.string.watch_recording_title)
            }
            setRecordingTitle()
            toolbar.action(getString(R.string.rename_recording)) {
                editRecordingName(recordingNames.manualName(dir, runId)) { name ->
                    recordingNames.save(dir, name, runId)
                    setRecordingTitle()
                }
            }
            restoreFile = state?.getString("playingFile")?.let(::File)
            restoreMs = state?.getInt("playingOffset") ?: 0
            toolbar.action(getString(R.string.audio_files)) {
                player.pauseForNavigation()
                startActivity(Intent(this, LibraryActivity::class.java).putExtra("segments", dir.path).putExtra("files", true)
                    .putExtra("watchRun", runId).putExtra("watchRunTitle", intent.getStringExtra("watchRunTitle")))
            }
            if (runId == null) toolbar.action(getString(R.string.recording_details)) { showDetails(dir) }
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(12))
            }
            layout.addView(ScrollView(this).apply { addView(content) })
            player = RecordingPlayer(this)
            content.addView(MaterialCardView(this).apply {
                radius = dp(22).toFloat()
                strokeWidth = 0
                setCardBackgroundColor(MaterialColors.getColor(this, MaterialR.attr.colorPrimaryContainer))
                addView(player)
            })
            heading = TextView(this).apply { text = getString(R.string.loading); setPadding(0, dp(6), 0, dp(10)) }
            content.addView(heading)
            val digest = TextView(this).apply {
                setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyLarge)
                setPaddingRelative(dp(4), dp(6), dp(4), dp(6))
            }
            content.addView(digest)
            updateOverview = {
                setRecordingTitle()
                val saved = recordingNames.overview(dir, runId)
                digest.visibility = if (saved == null) View.GONE else View.VISIBLE
                if (saved != null) {
                    val label = getString(if (saved.sampled) R.string.overview_from_excerpts else R.string.overview_from_transcript)
                    digest.text = android.text.SpannableStringBuilder(saved.value.summary).apply {
                        val meta = length
                        append("\n").append(label).append(" · ").append(saved.value.keywords.joinToString(" · "))
                        setSpan(android.text.style.RelativeSizeSpan(0.84f), meta, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(android.text.style.ForegroundColorSpan(MaterialColors.getColor(digest, MaterialR.attr.colorOnSurfaceVariant)),
                            meta, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
            updateOverview?.invoke()
            toolbar.action(getString(R.string.overview_generate)) {
                val choice = AsrChoice.from(getSharedPreferences("asr-model", MODE_PRIVATE).getString("selected", null))
                val job = RecordingOverviewWorker.enqueue(this, dir, choice, runId, automatic = false)
                if (job == null) message(getString(R.string.overview_needs_model)) else {
                    WorkManager.getInstance(this).getWorkInfoByIdLiveData(job).observe(this) { info ->
                        if (info != null) message(when (info.state) {
                            WorkInfo.State.SUCCEEDED -> ""
                            WorkInfo.State.FAILED -> info.outputData.getString("error") ?: getString(R.string.overview_insufficient)
                            WorkInfo.State.CANCELLED -> ""
                            else -> getString(R.string.overview_generating)
                        })
                    }
                }
            }
            fun entry(label: Int, iconId: Int, onClick: () -> Unit) = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                setText(label)
                setIconResource(iconId)
                iconPadding = dp(16)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setOnClickListener { onClick() }
                content.addView(this)
            }
            if (runId == null) entry(R.string.transcript, R.drawable.ic_transcript) { openTranscript(dir) }
            else entry(R.string.watch_full_archive, R.drawable.ic_next) { enterSession(dir) }
            if (dir.isPhoneSession() && File(dir, CaptionJournal.FILE).isFile) {
                captionPreview = LiveCaptionPreview(this).also(content::addView)
            }
            entry(R.string.dual_timeline, R.drawable.ic_align) { showAlignedSources() }
            if (!dir.isPhoneSession() && runId == null) {
                entry(R.string.session_marks, R.drawable.ic_marker) { showMarks(dir) }
                entry(R.string.session_motion, R.drawable.ic_pulse) { showContext(dir) }
            }
            status = TextView(this).apply { visibility = View.GONE }
            content.addView(status)
            setContentView(layout)
            return
        }
        if (dir == null) {
            syncAction = toolbar.action(getString(R.string.sync_watch), true) { if (RecordingSyncService.running) pauseSync() else startSync() }
            syncAction.setIcon(R.drawable.ic_sync_recordings)
            pausePending = toolbar.action(getString(R.string.pause_pending)) { pauseSync() }
            toolbar.action(getString(R.string.batch_pick)) { pickTranscriptionBatch(shown.filter { it.hasAudio }.map { it.file }.distinct()) }
            toolbar.action(getString(R.string.batch_queue)) { showTranscriptionQueue() }
            toolbar.action(getString(R.string.experimental)) {
                showExperiments(this, if (PhoneInference.capabilities(this).offers(InferenceCapability.LIVE_SINGLE_CPU)) ::chooseLiveEncoder else null, ::chooseLiveModel)
            }
            val dock = LiveRecordingDock(this)
            capturePanel = dock
            val capture = dock.controls
            val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            capture.addView(actions)
            recordAction = MaterialButton(this).apply {
                minimumHeight = dp(48)
                cornerRadius = dp(24)
                insetTop = 0
                insetBottom = 0
                isAllCaps = false
                backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorTertiary))
                val ink = MaterialColors.getColor(this, MaterialR.attr.colorOnTertiary)
                setTextColor(ink)
                iconTint = ColorStateList.valueOf(ink)
                setOnClickListener { phoneRecording() }
            }
            actions.addView(recordAction)
            actions.addView(View(this), LinearLayout.LayoutParams(actions.dp(6), 1, 1f))
            liveSwitch = MaterialButton(this).apply {
                cornerRadius = dp(24)
                isCheckable = true
                contentDescription = getString(R.string.live_switch)
                tooltipText = contentDescription
                setIconResource(R.drawable.ic_caption_control)
                iconSize = dp(24)
                iconPadding = 0
                insetTop = 0
                insetBottom = 0
                setPadding(0, 0, 0, 0)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                setOnClickListener {
                    if (isChecked && !LiveAsrEngine.installed(this@RecordingLibraryActivity)) {
                        isChecked = false
                        if (LiveAsrEngine.selected(this@RecordingLibraryActivity) == null) LiveModelDownload.enqueue(this@RecordingLibraryActivity)
                        else message(getString(R.string.live_model_missing))
                    } else captureState.edit().putBoolean(LiveModel.ENABLED, isChecked).apply()
                }
            }
            actions.addView(liveSwitch, LinearLayout.LayoutParams(actions.dp(48), actions.dp(48)))
            actions.addView(dock.expandButton, LinearLayout.LayoutParams(actions.dp(48), actions.dp(48)))
            recordStatus = TextView(this).apply {
                setTextAppearance(MaterialR.style.TextAppearance_Material3_BodySmall)
                setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
                setPaddingRelative(dp(12), 0, dp(12), dp(2))
            }
            capture.addView(recordStatus)
            WorkManager.getInstance(this).getWorkInfosForUniqueWorkLiveData(LiveModelDownload.WORK)
                .observe(this) { jobs ->
                    download = jobs.firstOrNull { !it.state.isFinished } ?: jobs.firstOrNull()
                    renderCapture()
                }
            openSaved = toolbar.action(getString(R.string.open_saved_session)) {
                captureState.getString(PhoneCaptureService.PLAYABLE_SESSION, null)?.let { id ->
                    val session = File(File(root, PHONE_SOURCE), id)
                    if (session.isDirectory) enterSession(session) else message(getString(R.string.live_audio_missing))
                }
            }
            LiveTranscription.display.observe(this, dock::update)
            if (state?.getBoolean("liveSheet") == true || (state == null && intent.action == RecordingLiveNotification.OPEN_LIVE))
                dock.post { dock.expand() }
        }
        search = (if (dir == null) SearchView(this, null, 0, R.style.LibrarySearch) else SearchView(this)).apply {
            isIconifiedByDefault = false
            queryHint = if (dir == null) getString(R.string.find_session) else getString(R.string.find_clip)
            setQuery(state?.getString("query").orEmpty(), false)
        }
        if (dir == null) {
            lateinit var filters: RadioGroup
            var searching = false
            fun updateSources() {
                filters.visibility = if (searching || source != SessionSource.ALL) View.VISIBLE else View.GONE
            }
            filters = sourceFilters(source) { selected ->
                source = selected
                updateSources()
                if (::list.isInitialized) filter(reset = true)
            }
            searchAction = librarySearchAction(toolbar, search, syncAction,
                state?.getBoolean("searchExpanded") == true || search.query.isNotEmpty()) { expanded ->
                searching = expanded
                updateSources()
            }
            updateSources()
            layout.addView(filters, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(filters.dp(16), filters.dp(4), filters.dp(16), filters.dp(4))
            })
            clearFilters = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                setText(R.string.clear_recording_filters)
                visibility = View.GONE
                setOnClickListener {
                    searchAction?.collapseActionView()
                    filters.check(filters.findViewWithTag<View>(SessionSource.ALL).id)
                }
            }
        } else layout.addView(search)
        status = TextView(this).apply {
            setPadding(dp(16), dp(4), dp(16), dp(4))
            visibility = View.GONE
        }
        layout.addView(status)
        if (dir == null) {
            recentWatchAction = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                visibility = View.GONE
                setOnClickListener { recentWatchRow?.let { enterSession(it.file, it) } }
                layout.addView(this, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            }
        }
        val tools = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, dp(8), 0) }
        heading = TextView(this).apply { text = if (dir == null) getString(R.string.sessions) else getString(R.string.clips); textSize = 16f }
        if (dir == null) heading.visibility = View.GONE
        tools.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        if (dir != null) {
            val sort = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                text = orderLabel()
                setOnClickListener { view ->
                    PopupMenu(this@RecordingLibraryActivity, view).apply {
                        menu.add("最近存入在前").setOnMenuItemClickListener { changeOrder(false, view as Button); true }
                        menu.add("按录制轮次和片段").setOnMenuItemClickListener { changeOrder(true, view as Button); true }
                    }.show()
                }
            }
            tools.addView(sort)
        }
        layout.addView(tools)
        list = ListView(this).apply {
            adapter = this@RecordingLibraryActivity.adapter
            isFastScrollEnabled = true
            itemsCanFocus = true
            if (dir == null) divider = null
        }
        empty = TextView(this).apply { gravity = Gravity.CENTER; text = getString(R.string.loading) }
        val emptyState = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(empty)
            clearFilters?.let { addView(it) }
        }
        val body = FrameLayout(this).apply { addView(list); addView(emptyState) }
        list.emptyView = emptyState
        layout.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        player = RecordingPlayer(this)
        layout.addView(player)
        capturePanel?.let { card ->
            val inset = card.dp(12)
            body.addView(card, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                setMargins(card.dp(16), 0, card.dp(16), inset)
            })
            list.clipToPadding = false
            card.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateCaptureDockInset() }
        }
        search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean { search.clearFocus(); return true }
            override fun onQueryTextChange(newText: String?): Boolean { filter(reset = true); return true }
        })
        setContentView(layout)
        layout.requestFocus()
    }

    private fun orderLabel() = if (orderByGroup) "按录制轮次 ▾" else "最近存入 ▾"
    private fun chooseLiveModel() {
        val capabilities = PhoneInference.capabilities(this)
        val installed = AsrChoice.choices.filter {
            it.family != AsrFamily.SENSE && capabilities.offers(it.processor.capability) && LiveAsrEngine.installed(this, it)
        }
        val choices = listOf("X-ASR") + installed.map { it.label }
        val selected = LiveAsrEngine.selected(this)
        MaterialAlertDialogBuilder(this).setTitle(R.string.live_model_choice)
            .setSingleChoiceItems(choices.toTypedArray(), installed.indexOf(selected) + 1) { dialog, index ->
                LiveAsrEngine.select(this, installed.getOrNull(index - 1))
                renderCapture()
                dialog.dismiss()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseLiveEncoder() {
        if (importingLiveModel) return
        if (!LiveModel.installed(this)) {
            message(getString(R.string.live_need_base))
            return
        }
        val choices = arrayOf(getString(R.string.live_original), getString(R.string.live_single))
        MaterialAlertDialogBuilder(this).setTitle(R.string.live_encoder)
            .setSingleChoiceItems(choices, if (LiveModel.singleEnabled(this)) 1 else 0) { dialog, index ->
                dialog.dismiss()
                if (index == 1 && !LiveModel.singleFile(this).isFile) {
                    MaterialAlertDialogBuilder(this).setMessage(R.string.live_single_help)
                        .setPositiveButton(R.string.choose_folder) { _, _ ->
                            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 5)
                        }.setNegativeButton(android.R.string.cancel, null).show()
                } else LiveModel.useSingle(this, index == 1)
            }.show()
    }
    private fun changeOrder(group: Boolean, button: Button) {
        if (group == orderByGroup) return
        orderByGroup = group
        button.text = orderLabel()
        filter(reset = true)
    }

    private fun renderCapture() {
        val active = PhoneCaptureService.running
        val savedState = captureState.getString("state", null)
        val saving = active && savedState == PhoneCaptureService.STOPPING
        val finishing = active && savedState == PhoneCaptureService.FINISHING_CAPTIONS
        updateCaptureDock()
        recordAction.isEnabled = !saving && !finishing
        recordAction.setIconResource(if (active) R.drawable.ic_stop_record else R.drawable.ic_record_dot)
        recordAction.setText(when {
            saving -> R.string.record_saving
            finishing -> R.string.record_saved
            active -> R.string.stop_save
            else -> R.string.record_phone
        })
        liveSwitch.isEnabled = !active && !importingLiveModel && download?.state?.isFinished != false
        liveSwitch.isChecked = captureState.getBoolean(LiveModel.ENABLED, false) && LiveAsrEngine.installed(this)
        liveSwitch.iconTint = ColorStateList.valueOf(MaterialColors.getColor(liveSwitch, if (liveSwitch.isChecked)
            MaterialR.attr.colorOnSecondaryContainer else MaterialR.attr.colorOnSurfaceVariant))
        liveSwitch.backgroundTintList = ColorStateList.valueOf(if (liveSwitch.isChecked)
            MaterialColors.getColor(liveSwitch, MaterialR.attr.colorSecondaryContainer) else android.graphics.Color.TRANSPARENT)
        capturePanel?.recordingState(liveSwitch.isChecked && !saving && !finishing, active && !saving && !finishing)
        val playable = (!active || finishing) && captureState.contains(PhoneCaptureService.PLAYABLE_SESSION)
        openSaved.isVisible = playable
        recordStatus.text = when {
            saving -> ""
            finishing -> getString(R.string.record_finishing_captions)
            active -> getString(R.string.record_source, inputLabel(captureState.getString("headset", null)))
            download?.state == WorkInfo.State.RUNNING -> {
                val percent = download?.progress?.getInt(LiveModelDownload.PERCENT, 0) ?: 0
                if (percent == 100) getString(R.string.live_importing) else getString(R.string.live_download_progress, percent)
            }
            download?.state == WorkInfo.State.ENQUEUED || download?.state == WorkInfo.State.BLOCKED ->
                getString(R.string.live_download_wait)
            download?.state == WorkInfo.State.FAILED && !LiveModel.installed(this) -> getString(R.string.live_download_error)
            captureState.getBoolean("active", false) -> getString(R.string.record_interrupted)
            savedState == "saved" -> if (playable) "" else getString(R.string.record_saved)
            savedState == "missing" -> getString(R.string.record_missing)
            savedState == "error" -> getString(R.string.record_stopped, captureState.getString("detail", null) ?: getString(R.string.record_error))
            else -> captureState.getString("status", "").orEmpty()
        }
        recordStatus.visibility = if (recordStatus.text.isEmpty()) View.GONE else View.VISIBLE
        capturePanel?.let { dock ->
            val params = dock.layoutParams ?: return@let
            val width = if (active || recordStatus.visibility == View.VISIBLE)
                ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
            if (params.width != width) {
                params.width = width
                dock.layoutParams = params
            }
        }
    }

    private fun updateCaptureDock() {
        capturePanel?.visibility = if (keyboardShown && !PhoneCaptureService.running) View.GONE else View.VISIBLE
        updateCaptureDockInset()
    }

    private fun updateCaptureDockInset() {
        val dock = capturePanel ?: return
        if (!::list.isInitialized) return
        val inset = if (dock.visibility == View.VISIBLE) dock.height + dock.dp(20) else 0
        if (list.paddingBottom != inset) list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, inset)
    }

    private fun phoneRecording() {
        if (PhoneCaptureService.running) {
            captureState.edit().putString("state", PhoneCaptureService.STOPPING).apply()
            startService(Intent(this, PhoneRecordingService::class.java).setAction(PhoneCaptureService.STOP))
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            val permissions = mutableListOf(android.Manifest.permission.RECORD_AUDIO)
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                permissions.add(android.Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(permissions.toTypedArray(), 3)
            return
        }
        val choices = PhoneMicrophone.available(getSystemService(android.media.AudioManager::class.java))
        if (choices.isEmpty()) { message(getString(R.string.record_no_mics)); return }
        MaterialAlertDialogBuilder(this).setTitle(getString(R.string.record_choose))
            .setItems(choices.map { it.label(this) }.toTypedArray()) { _, index ->
                val item = choices[index]
                startForegroundService(Intent(this, PhoneRecordingService::class.java).setAction(PhoneCaptureService.START)
                    .putExtra("input", item.id).putExtra("communication", item.communication))
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 3 && directory == null) {
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) phoneRecording()
            else message(getString(R.string.record_permission))
        }
    }

    private fun showAlignedSources() {
        val current = player.currentFile ?: return message(getString(R.string.audio_unavailable))
        val offset = player.currentOffset
        player.pauseForNavigation()
        io.execute {
            val result = runCatching { alignedSources(root, current, offset) }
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
                        startActivity(Intent(this, LibraryActivity::class.java).putExtra("segments", hit.file.parent)
                            .putExtra("alignedFile", hit.file.name).putExtra("alignedHash", hit.hash).putExtra("alignedMs", hit.offsetMs))
                    }.setNegativeButton(getString(R.string.close), null).show()
            }
        }
    }

    private fun startSync() {
        startForegroundService(Intent(this, SyncService::class.java))
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
    }
    private fun pauseSync() = startService(Intent(this, SyncService::class.java).setAction(RecordingSyncService.PAUSE))
    private fun renderSync() {
        val running = RecordingSyncService.running
        val pending = syncState.contains(RecordingSyncService.PENDING)
        syncAction.setIcon(if (running) R.drawable.ic_pause else R.drawable.ic_sync_recordings)
        syncAction.title = when { running -> getString(R.string.sync_pause); pending -> getString(R.string.sync_retry); else -> getString(R.string.sync_watch) }
        pausePending.isVisible = pending && !running
        val saved = syncState.getString("status", "").orEmpty()
        message(when {
            running && saved.isNotBlank() -> getString(R.string.sync_all_dates, saved)
            syncState.getBoolean("active", false) && !running -> getString(R.string.sync_interrupted)
            else -> saved
        })
        showRecentWatchAction()
    }

    private fun showRecentWatchAction() {
        val action = recentWatchAction ?: return
        val row = recentWatchRow
        val start = row?.recordedAt
        if (!RecordingSyncService.running || start == null) {
            action.visibility = View.GONE
            return
        }
        action.text = getString(R.string.open_recent_watch, dates.heading(row, null), start.format(dates.time))
        action.visibility = View.VISIBLE
    }
    private fun message(value: String) {
        status.text = value
        status.visibility = if (value.isBlank()) View.GONE else View.VISIBLE
    }
    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        TranscriptionQueue.reconcile(this)
        syncState.registerOnSharedPreferenceChangeListener(syncListener)
        recordingNames.overviews.registerOnSharedPreferenceChangeListener(overviewListener)
        updateOverview?.invoke()
        if (directory == null) {
            if (!returningFromSession && !RecordingSyncService.running && syncState.contains(RecordingSyncService.PENDING))
                startForegroundService(Intent(this, SyncService::class.java).setAction(RecordingSyncService.RESUME))
            returningFromSession = false
            renderSync()
            captureState.registerOnSharedPreferenceChangeListener(captureListener)
            renderCapture()
        }
        refresh()
    }
    override fun onStop() {
        recordingNames.overviews.unregisterOnSharedPreferenceChangeListener(overviewListener)
        refreshHandler.removeCallbacks(refreshAfterTransfer)
        refreshPending = false
        playRequest++
        syncState.unregisterOnSharedPreferenceChangeListener(syncListener)
        captureState.unregisterOnSharedPreferenceChangeListener(captureListener)
        super.onStop()
    }
    override fun onDestroy() {
        capturePanel?.collapse()
        io.shutdownNow()
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    private fun refresh() {
        val request = ++generation
        val dir = directory
        val previousStamp = loadedDirectoryStamp
        io.execute {
            try {
                val stamp = dir?.lastModified()
                if (stamp != null && stamp > 0 && stamp == previousStamp) return@execute
                val selectedRun = runId?.let { id ->
                    recordingIndex.runs(requireNotNull(dir)).firstOrNull { it.id == id }
                        ?: error(getString(R.string.watch_run_missing))
                }
                if (overview && dir != null) {
                    val playlist = loadSessionPlayback(dir, selectedRun)
                    val preview = if (captionPreview == null) emptyList() else
                        runCatching { CaptionJournal(dir).preview() }.getOrDefault(emptyList())
                    val run = if (preview.isEmpty()) null else runCatching { directoryTimeline(dir).singleOrNull() }.getOrNull()
                    runOnUiThread {
                        if (request != generation || isFinishing || isDestroyed) return@runOnUiThread
                        val resume = player.currentFile ?: restoreFile
                        val ms = if (player.currentFile != null) player.currentOffset else restoreMs
                        player.bind(playlist, resume, ms)
                        waitingForRunAudio = selectedRun != null && playlist.tracks.isEmpty()
                        captionPreview?.bind(preview) { line -> playCaption(dir, run, line) }
                        intent.getStringExtra("alignedFile")?.let { name ->
                            val track = playlist.tracks.firstOrNull { it.file.name == name &&
                                it.span?.hash == intent.getStringExtra("alignedHash") }
                            if (track == null) message("对应原音缺失或校验失败")
                            else player.playFrom(track.file, intent.getIntExtra("alignedMs", 0))
                            intent.removeExtra("alignedFile")
                        }
                        restoreFile = null
                        heading.text = listOf(if (playlist.tracks.isEmpty()) getString(R.string.no_audio_phone) else "", playlist.note)
                            .filter(String::isNotEmpty).joinToString("\n")
                        heading.visibility = if (heading.text.isEmpty()) View.GONE else View.VISIBLE
                        loadedDirectoryStamp = stamp
                    }
                    return@execute
                }
                var expected = emptyMap<String, String>()
                var mapped = emptyMap<String, PlaybackSpan>()
                val rows = if (dir == null) {
                    val locale = resources.configuration.locales[0]
                    root.walkTopDown().filter { it.isAudioSegment() || it.name == SyncCatalogFile.FILE }
                        .groupBy { it.parentFile!! }.flatMap { (session, files) ->
                            val local = files.filter { it.name != SyncCatalogFile.FILE }.mapTo(mutableSetOf()) { it.name }
                            val runs = if (session.isPhoneSession()) emptyList() else recordingIndex.runs(session)
                            val source = sourceName(session)
                            val listing = watchRecordingListing(runs, local)
                            val rows = listing.entries.map { (run, received) ->
                                val progress = when (received) {
                                    0 -> getString(R.string.await_audio)
                                    run.files.size -> getString(R.string.watch_run_ready)
                                    else -> getString(R.string.watch_run_available, received, run.files.size)
                                }
                                val digest = recordingNames.overview(session, run.id)?.value
                                sessionRow(session, "$source · $progress", locale, recordingNames.manualName(session, run.id) ?: digest?.title,
                                    run.startedAt(), run.id, digest?.keywords.orEmpty()).copy(hasAudio = received > 0)
                            }
                            if (!listing.needsArchive) rows else {
                                val availability = getString(if (local.isEmpty()) R.string.await_audio else R.string.available_audio)
                                val digest = recordingNames.overview(session, null)?.value
                                val name = recordingNames.manualName(session) ?: digest?.title ?: if (session.isPhoneSession()) null else getString(R.string.watch_archive)
                                rows + sessionRow(session, "$source · $availability", locale, name, keywords = digest?.keywords.orEmpty()).copy(hasAudio = local.isNotEmpty())
                            }
                        }.sortedWith(compareByDescending<BrowserRow> { it.recordedAt }.thenBy { it.key })
                } else {
                    val hasTimeline = File(dir, TimelineJournal.FILE).isFile
                    val session = if (hasTimeline || selectedRun != null) loadAudioSession(dir, run = selectedRun) else null
                    val clips = session?.clips.orEmpty()
                    val catalog = session?.catalog ?: runCatching { SyncCatalogFile.read(dir) }.getOrNull()
                    val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
                    expected = session?.runs.orEmpty().flatMap { it.spans }.associate { it.file to it.hash } + catalog?.hashes.orEmpty()
                    mapped = session?.mapped.orEmpty().associate { it.file.name to it.span!! }
                    val byFile = clips.associateBy { it.file }
                    val files = session?.clips?.map { it.file } ?: localSegments(dir)
                    files.map { file ->
                        val clip = byFile[file]
                        val wall = clip?.span?.takeUnless { clip.hashMismatch }?.let { clip.run?.timeAt(it.file, 0) }
                        val modified = file.lastModified()
                        segmentRow(file, modified, clock.format(Date(modified)), wall?.let { clock.format(Date(it)) })
                    }
                }
                runOnUiThread {
                    if (request != generation || isFinishing || isDestroyed) return@runOnUiThread
                    all = rows; hashes = expected; spans = mapped
                    if (dir == null) {
                        recentWatchRow = rows.firstOrNull {
                            it.runId != null && it.hasAudio && it.recordedAt != null
                        }
                        showRecentWatchAction()
                    }
                    loadedDirectoryStamp = stamp
                    filter(reset = false)
                }
            } catch (e: Exception) {
                runOnUiThread { if (request == generation && !isDestroyed) {
                    if (overview) heading.text = "读取录音失败" else empty.text = "读取录音失败"
                    message(e.localizedMessage.orEmpty())
                } }
            }
        }
    }
    private fun filter(reset: Boolean) {
        val term = search.query.toString().trim().lowercase(Locale.ROOT)
        val pos = if (reset) null else anchorPath ?: shown.getOrNull(list.firstVisiblePosition)?.key?.takeIf { list.firstVisiblePosition > 0 }
        val top = if (anchorPath != null) anchorTop else list.getChildAt(0)?.top ?: 0
        val matches = all.filter { (directory != null || source.includes(it)) && (term.isEmpty() || it.matches(term)) }
        shown = if (directory == null || orderByGroup) matches
            else matches.sortedWith(compareByDescending<BrowserRow> { it.storedMs }.thenByDescending { it.file.name })
        heading.text = getString(R.string.num_rows, getString(if (directory == null) R.string.sessions else R.string.clips), shown.size)
        heading.visibility = if (directory == null) View.GONE else View.VISIBLE
        empty.text = when {
            term.isNotEmpty() -> getString(R.string.no_matches)
            directory != null -> getString(R.string.no_received_files)
            source != SessionSource.ALL -> getString(R.string.source_no_matches)
            else -> getString(R.string.empty_library)
        }
        clearFilters?.visibility = if (term.isNotEmpty() || source != SessionSource.ALL) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        val index = shown.indexOfFirst { it.key == pos }
        if (index >= 0) list.setSelectionFromTop(index, top) else if (reset || pos == null) list.setSelection(0)
        if (all.isNotEmpty() || reset) anchorPath = null
    }

    private inner class RowView : LinearLayout(this@RecordingLibraryActivity) {
        val main = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(4), dp(10))
            isFocusable = true
        }
        val title = TextView(context).apply { setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium) }
        val detail = TextView(context).apply { setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium) }
        val more = ImageButton(context, null, android.R.attr.borderlessButtonStyle).apply { setImageResource(R.drawable.ic_more) }
        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            val attr = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)
            main.setBackgroundResource(attr.resourceId)
            main.addView(title); main.addView(detail)
            addView(main, LayoutParams(0, -2, 1f))
            if (directory != null) addView(more, LayoutParams(dp(52), dp(52)))
        }
    }
    private inner class Rows : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = getItem(position)
            if (directory == null) {
                val row = convertView as? SessionListRow ?: SessionListRow(this@RecordingLibraryActivity)
                row.bind(item, dates.heading(item, shown.getOrNull(position - 1)), dates.time) {
                    search.clearFocus()
                    enterSession(item.file, item)
                }
                return row
            }
            val row = convertView as? RowView ?: RowView()
            row.title.text = item.title
            row.detail.text = item.subtitle
            row.main.contentDescription = "${item.title}，${item.subtitle}"
            row.main.setOnClickListener {
                search.clearFocus()
                playSegment(item.file)
            }
            if (directory != null) {
                row.more.contentDescription = "${item.title}的更多操作"
                row.more.setOnClickListener { anchor ->
                    PopupMenu(this@RecordingLibraryActivity, anchor).apply {
                        menu.add("本段文字稿").setOnMenuItemClickListener { openTranscript(item.file); true }
                        menu.add("导出音频").setOnMenuItemClickListener { export(item.file); true }
                    }.show()
                }
            }
            return row
        }
    }
    private fun playSegment(file: File) {
        val span = spans[file.name]
        val hash = hashes[file.name] ?: span?.hash
        if (hash == null) {
            playRequest++
            player.play(file)
        } else playVerified(file, 0, span, hash)
    }
    private fun enterSession(session: File, row: BrowserRow? = null) {
        returningFromSession = true
        startActivity(Intent(this, LibraryActivity::class.java).putExtra("segments", session.path)
            .putExtra("watchRun", row?.runId).putExtra("watchRunTitle", row?.title)
            .putExtra("recordingTime", row?.recordedAt?.format(dates.time)))
    }

    private fun openTranscript(target: File) {
        if (::search.isInitialized) search.clearFocus()
        playRequest++
        player.pauseForNavigation()
        startActivity(Intent(this, TranscriptionActivity::class.java).putExtra("path", target.path))
    }

    private fun playCaption(dir: File, run: RunTimeline?, line: LiveLine) {
        val position = run?.let { it.locateFrame(line.start * it.rate / LiveTranscription.RATE) }
        if (position is MarkPosition.Audio) playVerified(File(dir, position.file), position.offsetMs, null, position.hash)
        else message(getString(R.string.live_audio_missing))
    }
    private fun export(file: File) {
        exporting = file
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (file.extension == "ogg") "audio/ogg" else "audio/aac"
            putExtra(Intent.EXTRA_TITLE, file.name)
        }, 1)
    }
    private fun showDetails(dir: File) {
        io.execute {
            val result = runCatching { describeSession(dir, loadAudioSession(dir)) }
            runOnUiThread {
                if (!isDestroyed && !isFinishing) MaterialAlertDialogBuilder(this).setTitle(getString(R.string.recording_details))
                    .setMessage(result.getOrElse { "无法读取录制详情" }).setPositiveButton(getString(R.string.close), null).show()
            }
        }
    }
    private data class ContextItem(val span: PlaybackSpan, val window: ContextWindow, val time: Long?)

    private fun showContext(dir: File) {
        Thread {
            val result = runCatching {
                directoryTimeline(dir).flatMap { run ->
                    run.spans.flatMap { span -> span.windows.values.map { window ->
                        ContextItem(span, window, run.timeAt(span.file, window.startMs.toLong()))
                    } }
                }
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                val items = result.getOrElse { message("无法读取录音上下文"); return@runOnUiThread }
                if (items.isEmpty()) message(getString(R.string.no_motion_samples))
                else contextDialog(dir, items, false)
            }
        }.start()
    }

    private fun contextDialog(dir: File, items: List<ContextItem>, byMotion: Boolean) {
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
                label.text = "%s　%d:%02d\n%s".format(t, sec / 60, sec % 60, item.window.description())
                return label
            }
        }
        MaterialAlertDialogBuilder(this).setTitle(if (byMotion) "录音上下文 · 活动由强到弱" else "录音上下文 · 时间顺序")
            .setAdapter(adapter) { _, i ->
                val item = sorted[i]
                playVerified(File(dir, item.span.file), item.window.startMs, item.span, item.span.hash)
            }.setNeutralButton(if (byMotion) "按时间" else "按活动强度") { _, _ -> contextDialog(dir, items, !byMotion) }
            .setNegativeButton(getString(R.string.close), null).show()
    }

    private fun playVerified(audio: File, offsetMs: Int, span: PlaybackSpan?, expected: String) {
        val request = ++playRequest
        Thread {
            val verified = runCatching { audio.sha256() == expected }.getOrDefault(false)
            runOnUiThread {
                if (isDestroyed || isFinishing || request != playRequest) return@runOnUiThread
                if (verified && overview) {
                    if (!player.playFrom(audio, offsetMs)) message(getString(R.string.audio_not_ready))
                } else if (verified) player.play(audio, offsetMs, span)
                else message(getString(R.string.audio_integrity_error))
            }
        }.start()
    }
    private fun showMarks(dir: File) {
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
                        is MarkPosition.Audio -> listOfNotNull("回听", spans[position.file]?.contextAt(position.offsetMs)?.description()).joinToString("\n")
                        MarkPosition.Omitted -> "此处静音已省略"
                        MarkPosition.Unknown -> "原音位置未知"
                    }
                    clock.format(java.util.Date(mark.wallMs)) + "　" + where
                }
                MaterialAlertDialogBuilder(this).setTitle("本次录音的标记")
                    .setItems(items.toTypedArray()) { _, i ->
                        val position = marks[i].second as? MarkPosition.Audio ?: return@setItems
                        val audio = File(dir, position.file)
                        spans[position.file]?.takeIf { it.hash == position.hash }?.let { playVerified(audio, position.offsetMs, it, it.hash) }
                    }.show()
            }
        }.start()
    }
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putBoolean("liveSheet", capturePanel?.expanded == true)
        if (overview && ::player.isInitialized) {
            state.putString("playingFile", player.currentFile?.path ?: restoreFile?.path)
            state.putInt("playingOffset", if (player.currentFile != null) player.currentOffset else restoreMs)
        }
        if (!::list.isInitialized) return
        state.putString("query", search.query.toString())
        state.putBoolean("searchExpanded", searchAction?.isActionViewExpanded == true)
        state.putString("source", source.name)
        state.putString("anchor", shown.getOrNull(list.firstVisiblePosition)?.key ?: anchorPath)
        state.putInt("top", list.getChildAt(0)?.top ?: anchorTop)
        state.putBoolean("orderByGroup", orderByGroup)
        state.putBoolean("returningFromSession", returningFromSession)
        state.putString("exportFile", exporting?.path)
    }
    @Deprecated("Uses platform document picker")
    override fun onActivityResult(request: Int, result: Int, data: android.content.Intent?) {
        super.onActivityResult(request,result,data)
        if (request == 4 || request == 5) {
            val tree = data?.data ?: return
            if (result != RESULT_OK || directory != null) return
            importingLiveModel = true
            renderCapture()
            message(getString(R.string.live_importing))
            io.execute {
                val imported = runCatching {
                    if (request == 5) {
                        importModel(applicationContext, tree, LiveModel.SINGLE_ID, mapOf(LiveModel.SINGLE_FILE to LiveModel.SINGLE_SHA))
                        LiveModel.useSingle(this, true)
                    } else {
                        importModel(applicationContext, tree, LiveModel.ID, LiveModel.weights)
                        captureState.edit().putBoolean(LiveModel.ENABLED, true).apply()
                    }
                }
                runOnUiThread {
                    if (isDestroyed || isFinishing) return@runOnUiThread
                    importingLiveModel = false
                    renderCapture()
                    message(imported.fold({ getString(if (request == 5) R.string.live_single_ready else R.string.live_enabled) },
                        { getString(R.string.live_import_failed, it.localizedMessage.orEmpty()) }))
                }
            }
            return
        }
        val file = exporting ?: return
        if (request != 1 || result != RESULT_OK) return
        val uri = data?.data ?: return
        Thread {
            val message = runCatching {
                requireNotNull(contentResolver.openOutputStream(uri)).use { dest -> file.inputStream().use { it.copyTo(dest) } }
                "已导出 " + file.name
            }.getOrElse { "导出失败：" + it.message }
            runOnUiThread { message(message) }
        }.start()
    }
}
