package dev.koememo.phone.transcription.presentation

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.AtomicFile
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R
import dev.koememo.phone.bootstrap.PhoneInference
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.navigationBar
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.speakers.infrastructure.SessionSpeakers
import dev.koememo.phone.speakers.infrastructure.SpeakerStore
import dev.koememo.phone.transcription.application.withPortableFallback
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.domain.sourceTime
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptBackend
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptHit
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptIndex
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptModel
import dev.koememo.phone.transcription.infrastructure.lab.TranscriptWorker
import dev.koememo.phone.transcription.infrastructure.lab.meetingNotes
import dev.koememo.phone.transcription.infrastructure.lab.meetingPrompt
import dev.koememo.phone.transcription.infrastructure.lab.stableDigest
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.LocalTranscription
import dev.koememo.phone.transcription.infrastructure.offline.readJson
import dev.koememo.phone.transcription.infrastructure.offline.writeJson
import dev.koememo.phone.transcription.infrastructure.transcriptLines
import dev.koememo.sync.sha256
import java.io.File
import java.util.concurrent.Executors
import org.json.JSONObject

abstract class TranscriptToolsActivity : AppCompatActivity() {
    private lateinit var directory: File
    private lateinit var engine: AsrChoice
    private lateinit var status: TextView
    private lateinit var form: LinearLayout
    private lateinit var query: EditText
    private lateinit var matches: LinearLayout
    private lateinit var results: LinearLayout
    private lateinit var player: RecordingPlayer
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var worker: TranscriptWorker? = null
    @Volatile private var closed = false
    private lateinit var session: String
    private var batches = emptyList<List<TranscriptLine>>()
    private var selection = 0
    private var pending: TranscriptModel? = null
    private var busy = false
    private val backendSettings by lazy { getSharedPreferences("transcript-inference", MODE_PRIVATE) }
    private val backends by lazy { PhoneInference.capabilities(this) }
    private val preferNpu get() = backendSettings.getBoolean("prefer_htp", true)
    private fun preferredBackend(model: TranscriptModel) = if (preferNpu && backends.offers(TranscriptBackend.HTP.capability(model)))
        TranscriptBackend.HTP else TranscriptBackend.CPU

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        directory = File(intent.getStringExtra("directory").orEmpty()).canonicalFile
        val root = File(filesDir, "audio").canonicalFile.toPath()
        if (!PhoneExperiments.enabled(this) || !directory.isDirectory ||
            directory.toPath() == root || !directory.toPath().startsWith(root)) { finish(); return }
        session = root.relativize(directory.toPath()).toString()
        engine = AsrChoice.from(intent.getStringExtra("engine"))
        selection = state?.getInt("selection") ?: 0
        pending = state?.getString("pending")?.let(TranscriptModel::valueOf)
        form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), 0) }
        query = EditText(this).apply {
            setSingleLine()
            setHint(R.string.semantic_query)
            setText(state?.getString("query").orEmpty())
        }
        matches = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        status = TextView(this)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        player = RecordingPlayer(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setOnApplyWindowInsetsListener { v, insets ->
                val safe = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                v.setPadding(safe.left,safe.top,safe.right,safe.bottom); insets
            }
            addView(navigationBar("文字稿实验", back = true))
            addView(ScrollView(context).apply { addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; addView(query); addView(matches); addView(form); addView(status); addView(results)
            }) }, LinearLayout.LayoutParams(-1,0,1f))
            addView(player)
        }
        page.isFocusableInTouchMode = true
        setContentView(page)
        work("正在读取已保存的文字稿") {
            val store = SpeakerStore(this, directory, SessionSpeakers(this, directory).method())
            val analysis = store.analysis(); val names = store.names()
            val windows = loadAudioSession(directory).clips.filterNot { it.hashMismatch }.flatMap { clip ->
                val data = LocalTranscription(this, clip, engine).snapshot()
                transcriptLines(this, clip, engine, analysis, names, data).filter { it.text.isNotBlank() }
            }
            val groups = mutableListOf<MutableList<TranscriptLine>>()
            var chars = 0
            for (line in windows) {
                val prev = groups.lastOrNull()
                if (prev == null || prev.last().clip.file != line.clip.file || prev.size >= 8 || chars + line.text.length > 1500) {
                    groups.add(mutableListOf()); chars = 0
                }
                groups.last().add(line); chars += line.text.length
            }
            ui { batches = groups; selection = selection.coerceIn(0, (groups.size - 1).coerceAtLeast(0)); showSaved() }
            if (groups.isEmpty()) "请先转写这次录音" else "${windows.size} 个已保存的文字窗口"
        }
    }
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out); if (::query.isInitialized) out.putString("query", query.text.toString()); out.putInt("selection", selection); out.putString("pending", pending?.name)
    }
    override fun onStop() { if (::player.isInitialized) player.suspendUpdates(); super.onStop() }
    override fun onStart() { super.onStart(); if (::player.isInitialized) player.resumeUpdates() }
    override fun onDestroy() {
        closed = true
        worker?.close()
        io.shutdownNow()
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }
    private fun ui(action: () -> Unit) = runOnUiThread { if (!closed && !isFinishing) action() }
    private fun work(message: String, action: () -> String) {
        if (busy) return
        busy = true; status.text = message; drawControls()
        io.execute {
            val outcome = runCatching { action() }.getOrElse {
                "实验未完成 · " + (it.localizedMessage ?: it.javaClass.simpleName)
            }
            ui { busy = false; status.text = outcome; drawControls() }
        }
    }
    private fun button(text: String, enabled: Boolean = true, action: () -> Unit) {
        form.addView(MaterialButton(this).apply { this.text = text; isEnabled = enabled && !busy; setOnClickListener { action() } })
    }
    private fun drawControls() {
        form.removeAllViews()
        query.isEnabled = !busy
        val availableModels = TranscriptModel.entries.filter { model ->
            TranscriptBackend.entries.any { backends.offers(it.capability(model)) }
        }
        query.visibility = if (availableModels.any { it.embedding }) android.view.View.VISIBLE else android.view.View.GONE
        for (model in availableModels.filter { it.embedding && it.file(this).isFile }) {
            button(getString(R.string.semantic_search, model.title), batches.isNotEmpty()) {
                val term = query.text.toString().trim()
                if (term.isEmpty()) query.error = getString(R.string.semantic_query)
                else search(model, term)
            }
        }
        for (model in availableModels.filterNot { it.file(this).isFile }) button("导入 ${model.title}") {
            pending = model; startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 1)
        }
        if (TranscriptModel.entries.any { backends.offers(TranscriptBackend.HTP.capability(it)) }) {
            button("推理处理器　" + if (preferNpu) "优先 NPU" else "CPU") {
                MaterialAlertDialogBuilder(this).setTitle("纪要和索引处理器")
                    .setSingleChoiceItems(arrayOf("优先 NPU", "CPU"), if (preferNpu) 0 else 1) { dialog, i ->
                        dialog.dismiss()
                        backendSettings.edit().putBoolean("prefer_htp", i == 0).apply()
                        drawControls(); showSaved()
                    }.show()
            }
        }
        if (batches.isEmpty()) return
        button("对照范围　${selection + 1} / ${batches.size}") {
            MaterialAlertDialogBuilder(this).setTitle("同一份文字输入")
                .setSingleChoiceItems(batches.mapIndexed { i, lines -> "${i + 1}　${lines.first().text.take(36)}" }.toTypedArray(), selection) { dialog, i ->
                    dialog.dismiss(); selection = i; drawControls(); showSaved()
                }.show()
        }
        val readers = listOf(TranscriptModel.MEETING, TranscriptModel.BASE)
        if (availableModels.containsAll(readers)) button("比较两种纪要", readers.all { it.file(this).isFile }) { compare(readers) }
        for (model in availableModels.filter { it.embedding }) {
            button("建立整场 ${model.title} 文字索引", model.file(this).isFile) {
                work("建立索引中") {
                    val lines = batches.flatten()
                    val backend = withWorker(model) { selected, infer ->
                        TranscriptIndex(this).use { index ->
                            index.build(session, engine.key, model, lines, infer, { done ->
                                check(!closed)
                                if (done % 10 == 0) ui { status.text = "${selected.label} 索引 $done / ${lines.size}" }
                            }, selected)
                        }
                    }
                    "${model.title} 索引已保存 · ${backend.label} · ${lines.size} 个原音位置"
                }
            }
        }
    }
    private fun search(model: TranscriptModel, term: String) {
        matches.removeAllViews()
        work(getString(R.string.semantic_working)) {
            val store = SpeakerStore(this, directory, SessionSpeakers(this, directory).method())
            val analysis = store.analysis()
            val names = store.names()
            val lines = loadAudioSession(directory).clips.filterNot { it.hashMismatch }.flatMap { clip ->
                transcriptLines(this, clip, engine, analysis, names, LocalTranscription(this, clip, engine).snapshot())
            }
            var hits = emptyList<TranscriptHit>()
            val processor = withWorker(model) { backend, infer ->
                TranscriptIndex(this).use { index ->
                    index.build(session, engine.key, model, lines, infer, { check(!closed) }, backend)
                    hits = index.search(session, engine.key, model, backend, lines, term, infer)
                }
            }
            ui {
                for (hit in hits) {
                    val line = hit.line
                    matches.addView(MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                        isAllCaps = false
                        gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                        val timestamp = line.wall?.let {
                            java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it))
                        } ?: "${line.clip.file.name} · ${sourceTime(line.start)}"
                        text = getString(R.string.semantic_hit, timestamp, line.text)
                        setOnClickListener { playHit(line) }
                    })
                }
            }
            getString(R.string.semantic_result, hits.size, model.title, processor.label)
        }
    }

    private fun playHit(line: TranscriptLine) {
        work(getString(R.string.semantic_verify)) {
            check(line.clip.file.sha256() == line.clip.hash) { getString(R.string.semantic_stale_audio) }
            val store = SpeakerStore(this, directory, SessionSpeakers(this, directory).method())
            val latest = transcriptLines(this, line.clip, engine, store.analysis(), store.names(),
                LocalTranscription(this, line.clip, engine).snapshot())
            check(latest.any { it.start == line.start && it.end == line.end && it.text == line.text }) {
                getString(R.string.semantic_stale_text)
            }
            ui { player.play(line.clip.file, line.start, line.clip.span, getString(R.string.semantic_original)) }
            getString(R.string.semantic_playing)
        }
    }

    @Deprecated("Platform document picker")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        val model = pending ?: return
        pending = null
        val tree = data?.data ?: return
        if (request == 1 && result == RESULT_OK) work("校验 ${model.title} 权重") {
            model.install(this, tree); "${model.title} 已就绪"
        }
    }
    private fun withWorker(model: TranscriptModel, call: (TranscriptBackend, (String) -> ByteArray) -> Unit): TranscriptBackend {
        fun execute(backend: TranscriptBackend): TranscriptBackend {
            var instance: TranscriptWorker? = null
            try {
                check(!closed)
                call(backend) { prompt ->
                    val current = instance ?: TranscriptWorker(this, model, backend).also {
                        instance = it
                        worker = it
                    }
                    check(!closed)
                    current.run(prompt)
                }
            } finally {
                worker = null
                instance?.close()
            }
            return backend
        }
        return withPortableFallback(preferredBackend(model), TranscriptBackend.CPU, { !closed }, { failure ->
            android.util.Log.w("KoeMemoGemma", "${model.name} accelerator unavailable; retrying on CPU", failure)
            ui { status.text = "${model.title} · NPU 不可用，正在用 CPU 重试" }
        }, ::execute)
    }
    private fun noteFile(model: TranscriptModel, lines: List<TranscriptLine>, preference: TranscriptBackend = preferredBackend(model)): AtomicFile {
        val fingerprint = stableDigest(org.json.JSONArray(listOf("notes-v1", session, engine.key, model.sha,
            lines.first().clip.file.name, lines.first().clip.hash) + lines.map { listOf(it.start, it.end, it.speaker, it.text) }).toString())
        val suffix = if (preference == TranscriptBackend.CPU) "" else "-htp-preferred"
        return AtomicFile(File(filesDir, "meeting-notes/$fingerprint$suffix.json"))
    }
    private fun compare(readers: List<TranscriptModel>) {
        val lines = batches[selection]
        work("正在对照") {
            val system = File(TranscriptModel.MEETING.file(this).parentFile, "system_prompt.txt").readText()
            val prompt = meetingPrompt(system, lines)
            for (model in readers) {
                check(!closed)
                ui { status.text = "正在生成 · ${model.title}" }
                val start = SystemClock.elapsedRealtime()
                withWorker(model) { backend, infer ->
                    val output = infer(prompt).decodeToString()
                    writeJson(noteFile(model, lines), JSONObject().put("output",output)
                        .put("backend", backend.name).put("elapsed_ms",SystemClock.elapsedRealtime() - start))
                }
                ui { showSaved() }
            }
            "对照完成 · 同一文字范围、提示词和贪心解码设置"
        }
    }
    private fun showSaved() {
        results.removeAllViews()
        val lines = batches.getOrNull(selection) ?: return
        for (model in listOf(TranscriptModel.MEETING, TranscriptModel.BASE)) {
            val data = readJson(noteFile(model, lines)) {
                readJson(noteFile(model, lines, TranscriptBackend.CPU), ::JSONObject)
            }
            if (!data.has("output")) continue
            val output = data.getString("output")
            results.addView(TextView(this).apply {
                val backend = TranscriptBackend.valueOf(data.optString("backend", TranscriptBackend.CPU.name))
                text = "${model.title} · ${backend.label} · ${data.getLong("elapsed_ms") / 1000.0} 秒"
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            })
            val notes = runCatching { meetingNotes(output, lines) }
            notes.onFailure { error -> results.addView(TextView(this).apply { text = "${error.message}\n$output" }) }
                .onSuccess { items ->
                    if (items.isEmpty()) results.addView(TextView(this).apply { text = "该模型未提取到要点" })
                    for (note in items) results.addView(MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                        text = "${sourceTime(note.start)}　${note.category}　${note.body}"
                        setOnClickListener {
                            val line = lines.first { it.start == note.start }
                            work("校验原音") {
                                check(line.clip.file.sha256() == line.clip.hash) { "原音校验失败" }
                                ui { player.play(line.clip.file, line.start, line.clip.span, "纪要引用原音") }; "已定位到原话"
                            }
                        }
                    })
                }
        }
    }
}
