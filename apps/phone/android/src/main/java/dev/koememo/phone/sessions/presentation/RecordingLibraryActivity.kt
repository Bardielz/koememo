package dev.koememo.phone.sessions.presentation

import dev.koememo.phone.settings.presentation.showAppearance
import dev.koememo.phone.presentation.colorStyle
import dev.koememo.phone.presentation.selectionFeedback

import dev.koememo.phone.transcription.presentation.TranscriptionLabel
import dev.koememo.phone.transcription.infrastructure.offline.OfflineTranscriptionJob
import dev.koememo.phone.transcription.presentation.transcriptionLabels
import dev.koememo.phone.sync.infrastructure.SyncPhase
import dev.koememo.phone.presentation.TaskMark
import dev.koememo.phone.presentation.TaskStatusText
import dev.koememo.phone.presentation.revealSwitch
import dev.koememo.phone.recording.infrastructure.label
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.*
import dev.koememo.phone.presentation.PhoneActivity
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.koememo.phone.transcription.infrastructure.LiveModelDownload
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.content.res.ColorStateList
import dev.koememo.phone.PhoneRecordingService
import dev.koememo.phone.R
import dev.koememo.phone.transcription.presentation.pickTranscriptionBatch
import dev.koememo.phone.transcription.presentation.showTranscriptionQueue
import dev.koememo.phone.transcription.infrastructure.offline.TranscriptionQueue
import dev.koememo.phone.SyncService
import dev.koememo.phone.TranscriptionActivity
import io.github.bardielz.fieldsignalkit.android.inference.AndroidInference
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.presentation.action
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.navigationBar
import dev.koememo.phone.recording.infrastructure.RecordingLiveNotification
import dev.koememo.phone.recording.infrastructure.PhoneCaptureService
import dev.koememo.phone.recording.infrastructure.RecordingInputs
import dev.koememo.phone.recording.infrastructure.WatchStreamService
import dev.koememo.phone.recording.infrastructure.inputLabel
import dev.koememo.phone.sessions.infrastructure.watchRecordingListing
import dev.koememo.phone.sessions.infrastructure.WatchRecordingIndex
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.sessions.infrastructure.isAudioSegment
import dev.koememo.phone.sessions.domain.PHONE_SOURCE
import dev.koememo.phone.sessions.domain.isPhoneSession
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.sessions.infrastructure.localSegments
import dev.koememo.phone.settings.presentation.showExperiments
import dev.koememo.phone.sync.infrastructure.RecordingSyncService
import dev.koememo.phone.sync.infrastructure.SyncCatalogFile
import io.github.bardielz.fieldsignalkit.android.inference.InferenceCapability
import dev.koememo.phone.transcription.infrastructure.LiveAsrEngine
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.AsrFamily
import dev.koememo.phone.transcription.infrastructure.LiveModel
import dev.koememo.phone.transcription.infrastructure.LiveTranscription
import dev.koememo.phone.transcription.infrastructure.offline.importModel
import dev.koememo.phone.transcription.presentation.LiveRecordingDock
import dev.koememo.sync.PlaybackSpan
import dev.koememo.sync.TimelineJournal
import dev.koememo.sync.sha256
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

abstract class RecordingLibraryActivity : PhoneActivity() {
    private val recordingIndex = WatchRecordingIndex()
    private val runId get() = intent.getStringExtra("watchRun")
    private val refreshHandler = android.os.Handler(android.os.Looper.getMainLooper())
    // A preference write on a worker may already have queued a callback on the
    // main looper when onStop unregisters us. onStart reloads the latest state.
    private val acceptsLibraryEvents get() =
        !isFinishing && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    private var refreshPending = false
    private val refreshAfterTransfer = Runnable {
        refreshPending = false
        if (acceptsLibraryEvents) refresh()
    }
    private val root get() = File(filesDir, "audio")
    private val captureState by lazy { getSharedPreferences(PhoneCaptureService.STATE, MODE_PRIVATE) }
    private lateinit var recordAction: MaterialButton
    private lateinit var inputAction: ImageButton
    private val inputs by lazy { RecordingInputs(this) { if (::inputAction.isInitialized) renderCapture() } }
    private var permissionStart: Bundle? = null
    private val tick = Runnable { renderRecordButton() }
    private lateinit var recordStatus: TextView
    private lateinit var openSaved: MenuItem
    private lateinit var liveSwitch: MaterialButton
    private var importingLiveModel = false
    private var download: WorkInfo? = null
    private val captureListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (!acceptsLibraryEvents) return@OnSharedPreferenceChangeListener
        if (directory == null) {
            renderCapture()
            if (key == "active" && !PhoneCaptureService.running) refresh()
        }
    }
    private val syncState by lazy { getSharedPreferences("sync_state", MODE_PRIVATE) }
    private val syncListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (!acceptsLibraryEvents) return@OnSharedPreferenceChangeListener
        if (directory == null) renderSync()
        if (key == "active" && !RecordingSyncService.running) refresh()
    }
    private val io = Executors.newSingleThreadExecutor()
    private var directory: File? = null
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
    private val overviewListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (directory == null && acceptsLibraryEvents) {
            refreshHandler.removeCallbacks(refreshAfterTransfer)
            refreshHandler.postDelayed(refreshAfterTransfer, 250)
        }
    }
    private var capturePanel: LiveRecordingDock? = null
    private var keyboardShown = false
    private var loadedDirectoryStamp: Long? = null
    private var exporting: File? = null
    private var anchorPath: String? = null
    private var anchorTop = 0
    private var recentWatchAction: MaterialButton? = null
    private var recentWatchRow: BrowserRow? = null
    private lateinit var status: TaskStatusText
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
    private var taskLabels = emptyMap<String, TranscriptionLabel>()
    private val tasksChanged: (File?) -> Unit = { file ->
        // Per-window transcript writes carry a file. Only task/clip changes affect the library.
        if (file == null && acceptsLibraryEvents) refreshTasks()
    }

    private fun refreshTasks() {
        val next = transcriptionLabels(TranscriptionQueue.entries(this))
        if (next != taskLabels) {
            taskLabels = next
            adapter.notifyDataSetChanged()
        }
    }


    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        permissionStart = state?.getBundle("permissionStart")
        intent.getStringExtra("segments")?.let {
            val dir = File(it).canonicalFile
            if (dir == root.canonicalFile || !dir.toPath().startsWith(root.canonicalFile.toPath()) || !dir.isDirectory) { finish(); return }
            directory = dir
            if (!intent.getBooleanExtra("files", false)) {
                startActivity(recordingReaderIntent(dir).apply {
                    intent.extras?.let { putExtras(it) }
                })
                finish()
                return
            }
        }
        io.execute {
            for (pending in File(filesDir, "phone-capture-pending").listFiles().orEmpty()) {
                if (PhoneCaptureService.running) break
                if (!pending.isDirectory) continue
                val journal = File(root, "$PHONE_SOURCE/${pending.name}/${TimelineJournal.FILE}")
                runCatching {
                    dev.koememo.recovery.RecordingRecovery.reconcile(journal, pending) { !PhoneCaptureService.running }
                }.onFailure { android.util.Log.w("RecordingRecovery", "Phone tail pending", it) }
            }
        }
        RecordingSyncService.libraryChanged.observe(this) {
            if (!refreshPending) {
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
        val toolbar = navigationBar(if (dir == null) getString(R.string.library) else getString(R.string.audio_files), dir != null)
        if (dir == null) {
            toolbar.setContentInsetsRelative(toolbar.dp(20), toolbar.dp(4))
            toolbar.titleMarginStart = 0
            toolbar.setTitleTextAppearance(this, if (colorStyle) R.style.ColorLibrary else R.style.KoeLibrary)
        }
        layout.addView(toolbar)
        if (dir != null) {
            val date = intent.getStringExtra("watchRunTitle") ?: sessionTitle(dir, resources.configuration.locales[0])
            toolbar.subtitle = recordingNames.get(dir, runId) ?: date
        }
        if (dir == null) {
            syncAction = toolbar.action(getString(R.string.sync_watch), true) { if (RecordingSyncService.running) pauseSync() else startSync() }
            syncAction.setIcon(R.drawable.ic_sync_recordings)
            pausePending = toolbar.action(getString(R.string.pause_pending)) { pauseSync() }
            toolbar.action(getString(R.string.batch_pick)) { pickTranscriptionBatch(shown) }
            toolbar.action(getString(R.string.batch_queue)) { showTranscriptionQueue() }
            toolbar.action(getString(R.string.appearance_title)) { showAppearance() }
            toolbar.action(getString(R.string.experimental)) {
                showExperiments(this, if (AndroidInference.capabilities(this).offers(InferenceCapability.LIVE_SINGLE_CPU)) ::chooseLiveEncoder else null, ::chooseLiveModel)
            }
            val dock = LiveRecordingDock(this)
            capturePanel = dock
            val capture = dock.controls
            val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            capture.addView(actions)
            recordAction = MaterialButton(this).apply {
                fontFeatureSettings = "tnum"
                val states = arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf())
                backgroundTintList = ColorStateList(states,
                    intArrayOf(MaterialColors.getColor(this, MaterialR.attr.colorSurfaceContainerHighest),
                        MaterialColors.getColor(this, MaterialR.attr.colorSurfaceContainerLowest))
                )
                val content = ColorStateList(states, intArrayOf(
                    MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant),
                    MaterialColors.getColor(this, MaterialR.attr.colorOnSurface)
                ))
                setTextColor(content)
                iconTint = ColorStateList(states, intArrayOf(
                    MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant),
                    MaterialColors.getColor(this, MaterialR.attr.colorTertiary)
                ))
                stateListAnimator = null
                elevation = 0f
                minimumHeight = dp(48)
                cornerRadius = dp(24)
                insetTop = 0
                insetBottom = 0
                isAllCaps = false
                setOnClickListener { selectionFeedback(); phoneRecording() }
            }
            actions.addView(recordAction)
            inputAction = ImageButton(this).apply {
                setImageResource(R.drawable.ic_record_inputs)
                val ripple = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                setBackgroundResource(ripple.resourceId)
                imageTintList = ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
                setOnClickListener { chooseRecordingInputs(inputs, ::renderCapture) }
            }
            actions.addView(inputAction, LinearLayout.LayoutParams(actions.dp(48), actions.dp(48)))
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
            WatchStreamService.state.observe(this) { renderCapture() }
            if (state?.getBoolean("liveSheet") == true || (state == null && intent.action == RecordingLiveNotification.OPEN_LIVE))
                dock.post { dock.expand() }
        }
        search = (if (dir == null) SearchView(this, null, 0, R.style.LibrarySearch) else SearchView(this)).apply {
            isIconifiedByDefault = false
            queryHint = if (dir == null) getString(R.string.find_session) else getString(R.string.find_clip)
            setQuery(state?.getString("query").orEmpty(), false)
        }
        if (dir == null) {
            val filters = sourceFilters(source) { selected ->
                val direction = selected.ordinal.compareTo(source.ordinal)
                source = selected
                if (::list.isInitialized && direction != 0) {
                    filter(reset = true)
                    val logicalStart = if (list.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1
                    list.revealSwitch(offsetX = direction * logicalStart * list.dp(10).toFloat())
                }
            }
            searchAction = librarySearchAction(toolbar, search, syncAction,
                state?.getBoolean("searchExpanded") == true || search.query.isNotEmpty())
            layout.addView(filters, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(filters.dp(8), 0, filters.dp(8), 0)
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
        status = TaskStatusText(this).apply {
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
            if (dir == null) { divider = null; isVerticalScrollBarEnabled = false }
        }
        if (dir == null && colorStyle) {
            // Keep the toolbar height stable so scrolling never changes the list anchor.
            var compact = false
            list.setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, state: Int) = Unit
                override fun onScroll(view: AbsListView, first: Int, visible: Int, count: Int) {
                    val scrolled = first > 0 || (view.getChildAt(0)?.top ?: 0) < -view.dp(12)
                    if (compact == scrolled) return
                    compact = scrolled
                    toolbar.setTitleTextAppearance(view.context, if (compact) R.style.KoeHeading else R.style.ColorLibrary)
                }
            })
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
            list.clipToPadding = true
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
        val capabilities = AndroidInference.capabilities(this)
        val installed = AsrChoice.choices.filter {
            it.family != AsrFamily.SENSE && it.processor.capability?.let(capabilities::offers) == true && LiveAsrEngine.installed(this, it)
        }
        val choices = listOf("X-ASR") + installed.map { it.displayName(this) }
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
        val remote = WatchStreamService.state.value
        val streaming = remote?.active == true
        renderRecordButton()
        inputAction.isEnabled = !active && !streaming
        val localInputs = if (inputAction.isEnabled) inputs.local() else emptyList()
        val chosen = listOfNotNull(inputs.microphone(localInputs)?.label(this), inputs.watch?.let { inputs.watches[it] })
        inputAction.contentDescription = (listOf(getString(R.string.record_inputs)) + chosen).joinToString(" · ")
        inputAction.tooltipText = inputAction.contentDescription
        liveSwitch.isEnabled = !active && !streaming && !importingLiveModel && download?.state?.isFinished != false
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
            active && PhoneCaptureService.firstFrameElapsed == 0L -> getString(R.string.record_preparing)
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
        if (remote != null && remote.label != 0 && (streaming || !active)) {
            recordStatus.text = listOf(recordStatus.text.toString(), getString(remote.label))
                .filter { it.isNotBlank() }.joinToString(" · ")
        }
        if (!active && !streaming && recordStatus.text.isBlank() && (inputs.watch != null || chosen.size == 1 && inputs.microphone(localInputs)?.headset != null))
            recordStatus.text = chosen.joinToString(" + ")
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

    private fun renderRecordButton() {
        refreshHandler.removeCallbacks(tick)
        val remote = WatchStreamService.state.value
        val local = PhoneCaptureService.running
        val phase = captureState.getString("state", null)
        val localStopping = phase == PhoneCaptureService.STOPPING || phase == PhoneCaptureService.FINISHING_CAPTIONS
        val canStop = local && !localStopping || remote?.active == true && remote.label != R.string.record_saving
        val active = local || remote?.active == true
        val since = listOfNotNull(PhoneCaptureService.firstFrameElapsed.takeIf { local && !localStopping && it > 0 },
            remote?.since?.takeIf { remote.active && it > 0 }).minOrNull()
        recordAction.isEnabled = canStop || !active && !inputs.waitingForSelectedWatch
        val icon = if (active) R.drawable.ic_stop_record else R.drawable.ic_record_dot
        if (recordAction.tag != icon) { recordAction.setIconResource(icon); recordAction.tag = icon }
        val label = when {
            !active -> getString(if (inputs.waitingForSelectedWatch) R.string.watch_discover else R.string.record_phone)
            !canStop -> getString(if (phase == PhoneCaptureService.FINISHING_CAPTIONS && local) R.string.record_saved else R.string.record_saving)
            since != null -> android.text.format.DateUtils.formatElapsedTime((android.os.SystemClock.elapsedRealtime() - since).coerceAtLeast(0) / 1000)
            local -> getString(R.string.record_preparing)
            else -> getString(R.string.watch_pending_short)
        }
        recordAction.text = label
        recordAction.contentDescription = if (canStop) getString(R.string.stop_notification) + " · " + label else label
        if (canStop && since != null && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))
            refreshHandler.postDelayed(tick, 1000 - (android.os.SystemClock.elapsedRealtime() - since).coerceAtLeast(0) % 1000)
    }

    private fun updateCaptureDock() {
        capturePanel?.visibility = if (keyboardShown && !PhoneCaptureService.running && WatchStreamService.state.value?.active != true) View.GONE else View.VISIBLE
        updateCaptureDockInset()
    }

    private fun updateCaptureDockInset() {
        val dock = capturePanel ?: return
        if (!::list.isInitialized) return
        val inset = if (dock.visibility == View.VISIBLE) dock.height + dock.dp(20) else 0
        if (list.paddingBottom != inset) list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, inset)
    }

    private fun phoneRecording() {
        val stopWatch = WatchStreamService.state.value?.active == true
        if (stopWatch) startService(Intent(this, WatchStreamService::class.java).setAction(WatchStreamService.STOP))
        if (PhoneCaptureService.running) {
            if (captureState.getString("state", null) == PhoneCaptureService.FINISHING_CAPTIONS) return
            captureState.edit().putString("state", PhoneCaptureService.STOPPING).apply()
            startService(Intent(this, PhoneRecordingService::class.java).setAction(PhoneCaptureService.STOP))
            return
        }
        if (stopWatch) return
        val item = inputs.microphone(inputs.local())
        val node = inputs.watch
        if (item == null && inputs.headsetSelected) {
            message(getString(R.string.record_missing))
            if (node == null) {
                chooseRecordingInputs(inputs, ::renderCapture)
                return
            }
        }
        if (item == null && node == null) { message(getString(R.string.record_no_mics)); return }
        val start = Bundle().apply {
            if (item != null) {
                putInt("input", item.id)
                putBoolean("communication", item.communication)
                putString("headset", item.headset)
            }
            putString("node", node)
        }
        if (item != null && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permissionStart = start
            val permissions = mutableListOf(android.Manifest.permission.RECORD_AUDIO)
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                permissions.add(android.Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(permissions.toTypedArray(), 3)
            return
        }
        startInputs(start)
    }

    private fun startInputs(start: Bundle) {
        if (WatchStreamService.state.value?.active != true)
            WatchStreamService.state.value = dev.koememo.phone.recording.infrastructure.WatchStreamState()
        if (start.containsKey("input")) startForegroundService(Intent(this, PhoneRecordingService::class.java)
            .setAction(PhoneCaptureService.START).putExtras(start))
        start.getString("node")?.let { startForegroundService(Intent(this, WatchStreamService::class.java).putExtra("node", it)) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 3 && directory == null) {
            val start = permissionStart ?: return
            permissionStart = null
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                start.remove("input")
                message(getString(R.string.record_permission))
            }
            startInputs(start)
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
        val stopping = RecordingSyncService.stopping
        syncAction.isEnabled = !stopping
        syncAction.setIcon(if (running) R.drawable.ic_pause else R.drawable.ic_sync_recordings)
        syncAction.iconTintList = ColorStateList.valueOf(getColor(when {
            stopping -> R.color.koe_outline
            running -> R.color.koe_secondary
            pending -> R.color.koe_sync_retry
            else -> R.color.koe_on_surface
        }))
        syncAction.title = when { stopping -> getString(R.string.sync_pausing); running -> getString(R.string.sync_pause); pending -> getString(R.string.sync_retry); else -> getString(R.string.sync_watch) }
        pausePending.isVisible = pending && !running
        val saved = syncState.getString("status", "").orEmpty()
        val phase = syncState.getString(RecordingSyncService.PHASE, null)
        val interrupted = syncState.getBoolean("active", false) && !running
        val mark = when {
            interrupted -> TaskMark.INTERRUPTED
            stopping || phase == SyncPhase.PAUSED.name -> TaskMark.PAUSED
            phase == SyncPhase.FAILED.name || phase == SyncPhase.WAITING.name -> TaskMark.INTERRUPTED
            running && phase == SyncPhase.DISCOVER.name -> TaskMark.PREPARING
            running -> TaskMark.SYNC
            phase == SyncPhase.COMPLETE.name -> TaskMark.COMPLETE
            else -> null
        }
        message(when {
            running && saved.isNotBlank() -> getString(R.string.sync_all_dates, saved)
            interrupted -> getString(R.string.sync_interrupted)
            else -> saved
        }, mark)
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
    private fun message(value: String, mark: TaskMark? = null) {
        status.showStatus(value, mark)
        status.visibility = if (value.isBlank()) View.GONE else View.VISIBLE
    }
    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        TranscriptionQueue.reconcile(this)
        syncState.registerOnSharedPreferenceChangeListener(syncListener)
        recordingNames.overviews.registerOnSharedPreferenceChangeListener(overviewListener)
        if (directory == null) {
            OfflineTranscriptionJob.listeners.add(tasksChanged)
            refreshTasks()
            inputs.start()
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
        OfflineTranscriptionJob.listeners.remove(tasksChanged)
        if (directory == null) inputs.stop()
        refreshHandler.removeCallbacks(tick)
        recordingNames.overviews.unregisterOnSharedPreferenceChangeListener(overviewListener)
        refreshHandler.removeCallbacks(refreshAfterTransfer)
        refreshPending = false
        playRequest++
        syncState.unregisterOnSharedPreferenceChangeListener(syncListener)
        captureState.unregisterOnSharedPreferenceChangeListener(captureListener)
        super.onStop()
    }
    override fun onResume() {
        super.onResume()
        if (::recordAction.isInitialized) refreshHandler.post(tick)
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
                var expected = emptyMap<String, String>()
                var mapped = emptyMap<String, PlaybackSpan>()
                val rows = if (dir == null) {
                    val locale = resources.configuration.locales[0]
                    val archive = root.listFiles().orEmpty().filter { it.isDirectory && it.name != PHONE_SOURCE }
                        .flatMap { recordingIndex.archive(it) }.associate { (folder, run, day) -> (folder to run.id) to day }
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
                                    run.startedAt(), run.id, digest?.keywords.orEmpty(), digest?.summary).copy(hasAudio = received > 0,
                                        archiveDay = archive[session to run.id] ?: run.startedAt().toLocalDate())
                            }
                            if (!listing.needsArchive) rows else {
                                val availability = getString(if (local.isEmpty()) R.string.await_audio else R.string.available_audio)
                                val digest = recordingNames.overview(session, null)?.value
                                val name = recordingNames.manualName(session) ?: digest?.title ?: if (session.isPhoneSession()) null else getString(R.string.watch_archive)
                                rows + sessionRow(session, "$source · $availability", locale, name, keywords = digest?.keywords.orEmpty(),
                                    summary = digest?.summary).copy(hasAudio = local.isNotEmpty(),
                                        archiveOnly = !session.isPhoneSession())
                            }
                        }.sortedWith(compareByDescending<BrowserRow> { it.archiveDay }.thenByDescending { it.recordedAt }.thenBy { it.key })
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
                        segmentRow(file, modified, clock.format(Date(modified)), wall?.let { clock.format(Date(it)) },
                            android.text.format.Formatter.formatShortFileSize(this, file.length()))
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
                    empty.text = "读取录音失败"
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
                val next = shown.getOrNull(position + 1)
                row.bind(item, dates.heading(item, shown.getOrNull(position - 1)),
                    next == null || next.archiveDay != item.archiveDay, dates.time, taskLabels[item.key]) { play ->
                    search.clearFocus()
                    enterSession(item.file, item, play)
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
                row.more.contentDescription = getString(R.string.segment_actions, item.title)
                row.more.setOnClickListener { anchor ->
                    PopupMenu(this@RecordingLibraryActivity, anchor).apply {
                        menu.add(R.string.segment_transcript).setOnMenuItemClickListener { openTranscript(item.file); true }
                        menu.add(R.string.segment_export).setOnMenuItemClickListener { export(item.file); true }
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
    private fun enterSession(session: File, row: BrowserRow? = null, play: Boolean = false) {
        returningFromSession = true
        startActivity(recordingReaderIntent(session).putExtra("watchRun", row?.runId).apply {
            if (play) action = PLAY_ON_OPEN
        })
    }

    private fun openTranscript(target: File) {
        if (::search.isInitialized) search.clearFocus()
        playRequest++
        player.pauseForNavigation()
        startActivity(Intent(this, TranscriptionActivity::class.java).putExtra("path", target.path))
    }

    private fun export(file: File) {
        exporting = file
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (file.extension == "ogg") "audio/ogg" else "audio/aac"
            putExtra(Intent.EXTRA_TITLE, file.name)
        }, 1)
    }

    private fun playVerified(audio: File, offsetMs: Int, span: PlaybackSpan?, expected: String) {
        val request = ++playRequest
        Thread {
            val verified = runCatching { audio.sha256() == expected }.getOrDefault(false)
            runOnUiThread {
                if (isDestroyed || isFinishing || request != playRequest) return@runOnUiThread
                if (verified) player.play(audio, offsetMs, span)
                else message(getString(R.string.audio_integrity_error))
            }
        }.start()
    }
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putBundle("permissionStart", permissionStart)
        state.putBoolean("liveSheet", capturePanel?.expanded == true)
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
