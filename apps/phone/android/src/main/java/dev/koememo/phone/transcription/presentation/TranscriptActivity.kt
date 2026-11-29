package dev.koememo.phone.transcription.presentation

import androidx.work.WorkManager
import androidx.work.WorkInfo
import androidx.lifecycle.LiveData
import dev.koememo.phone.speakers.infrastructure.SessionSpeakers
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptReviewWorker
import android.animation.ValueAnimator
import android.content.Intent
import android.content.SharedPreferences
import android.icu.text.BreakIterator
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R
import dev.koememo.phone.transcription.infrastructure.offline.TranscriptionQueue
import dev.koememo.phone.sessions.presentation.description
import dev.koememo.phone.SpeakerActivity
import dev.koememo.phone.TranscriptLabActivity
import dev.koememo.phone.bootstrap.PhoneInference
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.presentation.action
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.navigationBar
import dev.koememo.phone.sessions.domain.AudioSession
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.sessions.infrastructure.isAudioSegment
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.sessions.presentation.sessionTitle
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.speakers.infrastructure.SpeakerMethod
import dev.koememo.phone.speakers.infrastructure.SpeakerStore
import dev.koememo.phone.sync.infrastructure.RecordingSyncService
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.domain.ReadingPart
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as MaterialR
import dev.koememo.phone.transcription.domain.sourceTime
import dev.koememo.phone.transcription.domain.transcriptParagraphs
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptBackend
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptModel
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.AsrFamily
import dev.koememo.phone.transcription.infrastructure.offline.AsrProcessor
import dev.koememo.phone.transcription.infrastructure.offline.LocalTranscription
import dev.koememo.phone.transcription.infrastructure.offline.OfflineTranscriptionJob
import dev.koememo.phone.transcription.infrastructure.transcriptLines
import dev.koememo.phone.transcription.presentation.reading.ParagraphRail
import dev.koememo.phone.transcription.application.LiveCaptionSession
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.phone.transcription.infrastructure.CaptionJournal
import dev.koememo.sync.MarkPosition
import dev.koememo.sync.sha256
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import org.json.JSONObject

abstract class TranscriptActivity : AppCompatActivity() {
    private lateinit var sessionSpeakers: SessionSpeakers
    private lateinit var speakerStatus: TextView
    private lateinit var reviewStatus: TextView
    private var reviewJobs: LiveData<List<WorkInfo>>? = null
    private var speakerRunning = false
    private var speakerHeading = false
    private lateinit var target: File
    private lateinit var status: TextView
    private lateinit var action: Button
    private lateinit var modelAction: Button
    private var choice = AsrChoice.legacy
    private val modelSettings by lazy { getSharedPreferences("asr-model", MODE_PRIVATE) }
    private lateinit var search: EditText
    private lateinit var player: RecordingPlayer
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
    private val pages = linkedMapOf<File, Page>()
    private val adapter = Lines()
    private val captionAdapter by lazy { RecordedCaptionsAdapter(this) }
    private var captions = emptyList<LiveLine>()
    private var captionReadFailed = false
    private var preferCaptions: Boolean? = null
    private lateinit var switchSource: MaterialButton
    private val readingSettings by lazy { getSharedPreferences("transcript-reading", MODE_PRIVATE) }
    private lateinit var readingArea: LinearLayout
    private lateinit var rail: ParagraphRail
    private lateinit var list: ListView
    private var shown = emptyList<List<ReadingPart>>()
    private var animate: TranscriptLine? = null
    private val changed: (File?) -> Unit = { file ->
        if (file == null) controls()
        else if ((target.isDirectory && file.parentFile == target) || target == file) load(file)
    }

    private data class Page(val complete: Boolean, val lines: List<TranscriptLine>, val error: String? = null)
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
        sessionSpeakers = SessionSpeakers(this, directory)
        choice = OfflineTranscriptionJob.choice(this, target) ?: AsrChoice.from(modelSettings.getString("selected", null))
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isFocusableInTouchMode = true }
        layout.setOnApplyWindowInsetsListener { view, insets ->
            val safe = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom); insets
        }
        layout.addView(navigationBar(if (target.isDirectory) "整场文字稿" else "本段文字稿", back = true).apply {
            subtitle = if (target.isDirectory) RecordingNames(this@TranscriptActivity).get(target)
                ?: sessionTitle(target, resources.configuration.locales[0]) else target.name
            action("段落导航位置") { chooseRailSide() }
            action(getString(R.string.batch_queue)) { showTranscriptionQueue() }
            action(getString(R.string.batch_schedule)) {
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
                    TranscriptBackend.entries.any { backends.offers(it.capability(model)) }
                }) action("文字稿实验") {
                player.pauseForNavigation()
                startActivity(Intent(this@TranscriptActivity, TranscriptLabActivity::class.java)
                    .putExtra("directory", directory.path).putExtra("engine", choice.key))
            }
            action(getString(R.string.speaker_menu), true) { speakerMenu() }
            if (PhoneExperiments.enabled(this@TranscriptActivity))
                action(getString(R.string.review_menu)) { reviewMenu() }
        })
        modelAction = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            setOnClickListener { selectModel() }
        }
        layout.addView(modelAction)
        status = TextView(this).apply { setPadding(dp(16), dp(4), dp(16), dp(4)) }
        action = MaterialButton(this).apply { setOnClickListener { onTranscriptionAction() } }
        search = EditText(this).apply { setSingleLine(); hint = "搜索文字稿"; setText(state?.getString("query").orEmpty()) }
        layout.addView(action); layout.addView(status)
        speakerStatus = TextView(this).apply { setPadding(dp(16), 0, dp(16), 0) }
        reviewStatus = TextView(this).apply { setPadding(dp(16), 0, dp(16), 0) }
        layout.addView(speakerStatus)
        layout.addView(reviewStatus)
        if (state?.containsKey("prefer_captions") == true) preferCaptions = state.getBoolean("prefer_captions")
        switchSource = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            visibility = View.GONE
            setOnClickListener {
                preferCaptions = list.adapter !== captionAdapter
                filter()
                controls()
            }
        }
        layout.addView(switchSource)
        player = RecordingPlayer(this)
        layout.addView(search)
        list = ListView(this).apply {
            divider = null
            transcriptMode = AbsListView.TRANSCRIPT_MODE_NORMAL
            adapter = this@TranscriptActivity.adapter
            setOnItemClickListener { _, _, index, _ ->
                if (adapter === captionAdapter) playCaption(captionAdapter.getItem(index))
                else chooseWindow(shown[index].map { it.line }, false)
            }
            setOnItemLongClickListener { _, _, index, _ ->
                if (adapter === captionAdapter) return@setOnItemLongClickListener false
                chooseWindow(shown[index].map { it.line }, true)
                true
            }
            setOnTouchListener { _, event ->
                if (adapter !== captionAdapter && event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                    val position = pointToPosition(event.x.toInt(), event.y.toInt())
                    val row = getChildAt(position - firstVisiblePosition) as? TextView
                    val offset = row?.getOffsetForPosition(event.x - row.left, event.y - row.top)
                    val text = row?.text as? android.text.Spanned
                    speakerHeading = text != null && offset != null && offset in 0 until
                        (shown.getOrNull(position)?.firstOrNull()?.line?.speaker?.length ?: 0)
                    touched = if (text != null && offset != null && offset in 0..text.length)
                        text.getSpans(offset, offset, TranscriptLine::class.java).lastOrNull() else null
                }
                false
            }
        }
        rail = ParagraphRail(this) { index -> list.setSelectionFromTop(index, 0) }.apply { visibility = View.GONE }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, state: Int) {}
            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                val bottom = first > 0 && first + visible == total && !view.canScrollVertically(1)
                rail.update(total, if (bottom) total - 1 else first)
            }
        })
        readingArea = LinearLayout(this).apply {
            addView(list, LinearLayout.LayoutParams(0, -1, 1f))
        }
        placeRail(readingSettings.getBoolean("rail_right", false))
        layout.addView(readingArea, LinearLayout.LayoutParams(-1, 0, 1f))
        layout.addView(player)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = filter()
            override fun afterTextChanged(s: Editable?) {}
        })
        setContentView(layout)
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
        controls()
    }
    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        TranscriptionQueue.reconcile(this)
        visible = true
        player.resumeUpdates()
        OfflineTranscriptionJob.listeners.add(changed)
        syncState.registerOnSharedPreferenceChangeListener(syncListener)
        load()
    }
    override fun onStop() {
        OfflineTranscriptionJob.listeners.remove(changed)
        syncState.unregisterOnSharedPreferenceChangeListener(syncListener)
        visible = false
        if (::player.isInitialized) player.suspendUpdates()
        super.onStop()
    }
    override fun onDestroy() {
        io.shutdownNow()
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        preferCaptions?.let { state.putBoolean("prefer_captions", it) }
        if (::search.isInitialized) state.putString("query", search.text.toString())
    }

    private fun chooseRailSide() {
        MaterialAlertDialogBuilder(this).setTitle("段落导航位置")
            .setSingleChoiceItems(arrayOf("左侧", "右侧"), if (readingSettings.getBoolean("rail_right", false)) 1 else 0) { dialog, index ->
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
            LinearLayout.LayoutParams(rail.dp(48), ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun load(changedFile: File? = null) {
        val selectedModel = choice
        io.execute {
            try {
                val directory = if (target.isDirectory) target else target.parentFile!!
                val live: Result<List<LiveLine>>? = if (changedFile == null && target.isDirectory) runCatching {
                    if (File(target, CaptionJournal.FILE).isFile) CaptionJournal(target).read() else emptyList()
                } else null
                val session = if (changedFile == null) {
                    val speakers = SpeakerStore(this, directory, sessionSpeakers.method())
                    speakerData = speakers.analysis()
                    speakerNames = speakers.names()
                    loadAudioSession(directory, target.takeUnless { it == directory }).also { catalog = it }
                } else catalog ?: return@execute
                val changedHash = session.clips.firstOrNull { it.file == changedFile }?.hash
                val selected = session.clips.filter { (target == directory || it.file == target) &&
                    (changedFile == null || it.hash == changedHash) }
                val result = selected.associate { clip -> clip.file to try { readPage(clip, selectedModel) }
                    catch (e: Exception) { Page(false, emptyList(), "${clip.file.name} · ${e.localizedMessage}") } }
                ui {
                    if (selectedModel != choice) return@ui
                    val previousSize = pages[changedFile]?.lines?.size ?: 0
                    val redraw = changedFile == null || result.any { (file, page) -> pages[file]?.lines != page.lines }
                    if (live != null) {
                        captions = live.getOrDefault(emptyList())
                        captionReadFailed = live.isFailure
                    }
                    if (changedFile == null) pages.clear()
                    pages.putAll(result)
                    if (changedFile != null) animate = pages[changedFile]?.lines?.takeIf { it.size > previousSize }?.lastOrNull()
                    ready = true
                    if (redraw) filter()
                    controls()
                }
            } catch (e: Exception) { ui { status.text = "无法读取文字稿 · ${e.localizedMessage}" } }
        }
    }
    private fun readPage(clip: SessionClip, model: AsrChoice): Page {
        val checkpoint = LocalTranscription(this, clip, model)
        val data = checkpoint.snapshot()
        return Page(data.optBoolean("complete"), transcriptLines(this, clip, model, speakerData, speakerNames, data))
    }
    private fun filter() {
        val term = search.text.toString().trim()
        val offline = pages.values.flatMap { it.lines }
        val hasOffline = offline.any { it.text.isNotBlank() }
        val useCaptions = captions.isNotEmpty() && (!hasOffline || preferCaptions == true)
        if (ready && preferCaptions == null && (useCaptions || hasOffline)) preferCaptions = useCaptions
        switchSource.visibility = if (captions.isNotEmpty() && hasOffline) View.VISIBLE else View.GONE
        switchSource.setText(if (useCaptions) R.string.read_offline_text else R.string.read_recorded_captions)
        if (useCaptions) {
            captionAdapter.lines = if (term.isEmpty()) captions else captions.filter { it.label(this).contains(term, true) }
            if (list.adapter !== captionAdapter) list.adapter = captionAdapter
            rail.update(captionAdapter.count, list.firstVisiblePosition)
            return
        }
        shown = transcriptParagraphs(offline).filter { paragraph ->
            term.isEmpty() || paragraph.any { it.text.contains(term, true) || it.line.speaker.contains(term, true) }
        }
        if (list.adapter !== adapter) list.adapter = adapter
        adapter.notifyDataSetChanged()
        rail.update(shown.size, list.firstVisiblePosition)
    }
    private fun chooseWindow(lines: List<TranscriptLine>, editing: Boolean) {
        if (speakerHeading) {
            speakerHeading = false
            touched = null
            val line = lines.first()
            val ids = line.speakers.filter { it > 0 }
            if (ids.isEmpty()) speakerMenu() else {
                val method = sessionSpeakers.method()
                MaterialAlertDialogBuilder(this).setTitle(line.speaker)
                    .setItems((listOf(getString(R.string.review_listen)) + ids.map {
                        getString(R.string.speaker_rename, SpeakerStore.display(it, speakerNames))
                    }).toTypedArray()) { _, i ->
                        if (i == 0) play(line) else rename(method, ids[i - 1])
                    }.show()
            }
            return
        }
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
        val queue = TranscriptionQueue.tasks(this)
        val task = queue.firstOrNull { it.covers(target.path) && it.engine == choice.key }
        val mine = task != null
        val admitted = TranscriptionQueue.plan(this, queue)
        val waiting = task != null && task !in admitted
        val complete = pages.isNotEmpty() && pages.values.all { it.complete }
        modelAction.text = choice.label
        modelAction.contentDescription = "选择转写模型和处理器，当前 ${choice.label}"
        modelAction.isEnabled = !mine && !importing
        val model = choice.family.directory(this).isDirectory
        action.text = when {
            waiting -> getString(R.string.batch_prioritize)
            mine && task?.path != target.path -> getString(R.string.batch_pause_session)
            mine -> "暂停转写"
            complete -> "已完成转写"
            !model -> "导入 ${choice.family.label} 模型"
            queue.isNotEmpty() -> getString(R.string.batch_start_priority)
            target.isDirectory -> "开始／继续整场转写"
            else -> "开始／继续本段转写"
        }
        action.isEnabled = !importing && (mine || (ready && pages.isNotEmpty() && !complete))
        val last = OfflineTranscriptionJob.status(this, task?.path ?: target.path, choice)
        val detail = when {
            waiting -> getString(R.string.batch_position, queue.filterNot { it in admitted }.indexOf(task) + 1)
            task != null && !OfflineTranscriptionJob.running(task.token) -> getString(if (task.charging) R.string.batch_wait_charger else R.string.batch_scheduled)
            mine || last.isEmpty() -> last
            last.startsWith("正在转写") || last == "等待系统调度" || last.startsWith("系统暂缓") -> "任务已中断，可继续转写"
            else -> "上次任务 · $last"
        }
        val progress = when {
            !ready -> "正在读取录音…"
            list.adapter === captionAdapter -> getString(R.string.live_replay)
            pages.isEmpty() -> "等待音频同步"
            target.isDirectory && !complete -> "完整转写进度 ${100L * pages.values.count { it.complete } / pages.size}% · 点文字回听，长按校订"
            else -> "点文字回听，长按校订"
        }
        status.text = listOfNotNull((if (mine && detail.startsWith("正在转写")) "正在转写" else detail).takeIf { it.isNotEmpty() },
            pages.values.firstNotNullOfOrNull { it.error }?.let { "读取失败 · $it" },
            getString(R.string.live_read_error).takeIf { captionReadFailed }, progress).joinToString("\n")
    }
    private val backends by lazy { PhoneInference.capabilities(this) }

    private fun selectModel() {
        val processors = AsrProcessor.entries.filter { backends.offers(it.capability) }
        val families = AsrFamily.entries.filter { it == AsrFamily.SENSE || processors.isNotEmpty() }
        MaterialAlertDialogBuilder(this).setTitle("转写模型")
            .setSingleChoiceItems(families.map { it.label }.toTypedArray(), families.indexOf(choice.family)) { dialog, index ->
                dialog.dismiss()
                val family = families[index]
                if (family == AsrFamily.SENSE) changeModel(AsrChoice.legacy)
                else {
                    MaterialAlertDialogBuilder(this).setTitle("${family.label} · 推理处理器")
                        .setSingleChoiceItems(processors.map { it.label }.toTypedArray(), processors.indexOf(choice.processor)) { selector, which ->
                            selector.dismiss()
                            changeModel(AsrChoice(family, processors[which]))
                        }.setNegativeButton("取消", null).show()
                }
            }.setNegativeButton("取消", null).show()
    }
    private fun changeModel(selected: AsrChoice) {
        if (choice == selected) return
        choice = selected
        observeReview()
        modelSettings.edit().putString("selected", choice.key).apply()
        pages.clear()
        ready = false
        filter()
        controls()
        load()
    }
    private fun onTranscriptionAction() {
        try {
            val queue = TranscriptionQueue.tasks(this)
            val task = queue.firstOrNull { it.covers(target.path) && it.engine == choice.key }
            if (task != null && task in TranscriptionQueue.plan(this, queue)) TranscriptionQueue.remove(this, task.token)
            else if (choice.family.directory(this).isDirectory) OfflineTranscriptionJob.start(this, target, choice)
            else startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 1)
        } catch (e: Exception) { status.text = e.localizedMessage }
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
        if (request != 1 || result != RESULT_OK) {
            return
        }
        val tree = data?.data ?: return
        importing = true
        controls()
        io.execute {
            val resultText = runCatching { choice.family.install(this, tree); "模型已就绪" }.getOrElse { "导入失败 · ${it.message}" }
            ui { importing = false; controls(); status.text = resultText }
        }
    }
    private fun playCaption(line: LiveLine) {
        io.execute {
            val run = catalog?.runs?.singleOrNull()
            val audio = run?.locateFrame(line.start * run.rate / LiveCaptionSession.RATE) as? MarkPosition.Audio
            val clip = catalog?.clips?.firstOrNull { it.file.name == audio?.file && it.hash == audio.hash }
            if (audio != null && clip != null) playVerified(clip, audio.offsetMs)
            else ui { status.setText(R.string.live_audio_missing) }
        }
    }

    private fun play(line: TranscriptLine) {
        io.execute { playVerified(line.clip, line.start) }
    }

    private fun playVerified(clip: SessionClip, offset: Int) {
        val valid = runCatching { !clip.hashMismatch && clip.file.sha256() == clip.hash }.getOrDefault(false)
        ui {
            if (valid) player.play(clip.file, offset, clip.span, "这段原话")
            else status.text = "原音缺失或校验失败，请重新同步"
        }
    }
    private fun speakerMenu() {
        val methods = SpeakerMethod.entries
        val options = arrayOf(getString(if (speakerRunning) R.string.speaker_pause else R.string.speaker_run),
            getString(if (sessionSpeakers.automatic) R.string.speaker_auto_off else R.string.speaker_auto_on),
            getString(R.string.speaker_engine), getString(R.string.speaker_manage))
        fun manage() {
            player.pauseForNavigation()
            startActivity(Intent(this, SpeakerActivity::class.java).putExtra("directory", sessionSpeakers.directory.path))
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
                    val result = runCatching { SpeakerStore(this, sessionSpeakers.directory, method).rename(id, name) }
                    ui { result.onSuccess { load() }.onFailure { status.text = it.localizedMessage } }
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun observeReview() {
        reviewJobs?.removeObservers(this)
        reviewJobs = WorkManager.getInstance(this).getWorkInfosForUniqueWorkLiveData(TranscriptReviewWorker.name(target, choice))
        reviewJobs?.observe(this) { jobs ->
            val work = jobs.firstOrNull { !it.state.isFinished }
            reviewStatus.text = when {
                work != null -> getString(R.string.review_progress, work.progress.getInt("done", 0), work.progress.getInt("total", 0))
                jobs.firstOrNull()?.state == WorkInfo.State.SUCCEEDED -> getString(R.string.review_done)
                else -> jobs.firstOrNull()?.outputData?.getString("error")
            }
            reviewStatus.visibility = if (reviewStatus.text.isNullOrBlank()) View.GONE else View.VISIBLE
            if (work == null && jobs.isNotEmpty() && visible) load()
        }
    }

    private fun editGlossary() {
        val prefs = getSharedPreferences("confirmed-transcript-terms", MODE_PRIVATE)
        val key = sessionSpeakers.directory.path
        val before = prefs.getStringSet(key, emptySet()).orEmpty().toSet()
        val input = EditText(this).apply { setText(before.sorted().joinToString("\n")); minLines = 2 }
        MaterialAlertDialogBuilder(this).setTitle(R.string.review_glossary).setMessage(R.string.review_terms_hint).setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val terms = input.text.lines().map { it.trim().take(40) }.filter(String::isNotEmpty).toSet()
                synchronized(termLock) {
                    val latest = prefs.getStringSet(key, emptySet()).orEmpty()
                    prefs.edit().putStringSet(key, (latest - (before - terms)) + terms).apply()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun reviewMenu() {
        val options = listOf<Pair<Int, () -> Unit>>(
            R.string.review_auto_now to { startReview(contextual = true, automatic = true) },
            R.string.review_changes to ::showSuggestions,
            R.string.review_cancel to { WorkManager.getInstance(this).cancelUniqueWork(TranscriptReviewWorker.name(target, choice)); Unit },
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
            TranscriptReviewWorker.start(this, target, choice, contextual, automatic)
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
                                val key = sessionSpeakers.directory.path
                                synchronized(termLock) {
                                    prefs.edit().putStringSet(key, prefs.getStringSet(key, emptySet()).orEmpty() + pair.after).apply()
                                }
                            }
                        }
                        ui { result.onSuccess { load(line.clip.file) }.onFailure { status.text = it.localizedMessage } }
                    }
                }
            }.show()
    }

    private fun edit(line: TranscriptLine) {
        val selectedModel = choice
        val input = EditText(this).apply { setText(line.text) }
        fun save(replacement: String?) {
            io.execute {
                val outcome = runCatching { LocalTranscription(this, line.clip, selectedModel).correct(line.start, replacement, line.original, line.end) }
                ui { outcome.onSuccess { load(line.clip.file) }.onFailure { status.text = "保存校订失败 · ${it.localizedMessage}" } }
            }
        }
        MaterialAlertDialogBuilder(this).setTitle("校订文字").setMessage("识别原文　" + line.original).setView(input)
            .setPositiveButton("保存") { _, _ -> save(input.text.toString()) }
            .setNeutralButton("恢复识别原文") { _, _ -> save(null) }.setNegativeButton("取消", null).show()
    }

    private inner class Lines : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? TextView) ?: TextView(this@TranscriptActivity).apply {
                textSize = 16f
                val pad = (12 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
            }
            (row.tag as? ValueAnimator)?.cancel()
            val paragraph = shown[position]
            val first = paragraph.first().line
            val surface = MaterialColors.getColor(row, MaterialR.attr.colorSurface)
            val speakerId = first.speakers.singleOrNull()?.takeIf { it > 0 }
            val background = if (speakerId == null) surface else {
                val hue = ((speakerId * 137.508 + 84) % 360).toFloat()
                val seed = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.65f, 0.82f))
                val container = MaterialColors.getColorRoles(row.context, seed).accentContainer
                androidx.core.graphics.ColorUtils.blendARGB(surface, container, 0.65f)
            }
            row.setBackgroundColor(background)
            row.setTextColor(MaterialColors.getColor(row, MaterialR.attr.colorOnSurface))
            val heading = first.speaker + "　" + time(first) + if (paragraph.any { (line, _) ->
                line.edit == null && line.changes.any { it.accepted && it.automatic }
            }) "　" + getString(R.string.review_auto_badge) else ""
            val body = StringBuilder()
            var lastStart = 0
            val offsets = mutableListOf<Int>()
            for (part in paragraph) {
                lastStart = body.length
                offsets.add(lastStart)
                body.append(part.text)
            }
            val context = paragraph.mapNotNull { it.line.sensorWindow?.description() }.distinct().joinToString(" · ")
            fun render(text: CharSequence) = android.text.SpannableStringBuilder(heading).apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0)
                setSpan(android.text.style.RelativeSizeSpan(0.84f), 0, length, 0)
                val accent = when (first.speakers.singleOrNull()?.rem(3)) {
                    1 -> androidx.appcompat.R.attr.colorPrimary
                    2 -> com.google.android.material.R.attr.colorTertiary
                    0 -> com.google.android.material.R.attr.colorSecondary
                    else -> com.google.android.material.R.attr.colorOnSurfaceVariant
                }
                setSpan(android.text.style.ForegroundColorSpan(com.google.android.material.color.MaterialColors.getColor(row, accent)),
                    0, first.speaker.length, 0)
                append("\n")
                val base = length
                append(text)
                paragraph.forEachIndexed { i, part ->
                    val from = offsets[i]
                    val to = (from + part.text.length).coerceAtMost(text.length)
                    if (from < to) setSpan(part.line, base + from, base + to, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (context.isNotBlank()) {
                    val at = length
                    append("\n").append(context)
                    setSpan(android.text.style.RelativeSizeSpan(0.8f), at, length, 0)
                }
            }
            row.text = render(body)
            row.contentDescription = row.text.toString()
            val last = paragraph.last()
            if (last.line === animate && visible && (shown.getOrNull(position + 1)?.firstOrNull()?.line !== last.line)) {
                animate = null
                if (ValueAnimator.areAnimatorsEnabled() && !getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled) {
                    val breaks = BreakIterator.getCharacterInstance().apply { setText(last.text) }
                    val ends = generateSequence(breaks.first()) { breaks.next().takeUnless { it == BreakIterator.DONE } }.toList()
                    row.tag = ValueAnimator.ofInt(0, ends.lastIndex).apply {
                        duration = (ends.lastIndex * 40L).coerceAtMost(2400L)
                        addUpdateListener { row.text = render(body.substring(0, lastStart + ends[it.animatedValue as Int])) }
                        start()
                    }
                }
            }
            return row
        }
    }
    private companion object { val termLock = Any() }
    private fun ui(block: () -> Unit) = runOnUiThread { if (!isDestroyed && !isFinishing) block() }
}
