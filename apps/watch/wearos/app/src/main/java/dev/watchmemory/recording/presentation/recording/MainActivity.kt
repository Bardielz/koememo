package dev.watchmemory.recording.presentation.recording

import dev.watchmemory.recording.presentation.RotaryScrollView
import dev.watchmemory.bootstrap.AppGraph
import dev.watchmemory.SettingsActivity
import dev.watchmemory.recording.application.RecordingCommand
import dev.watchmemory.transfer.infrastructure.WatchLiveAudio
import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.Gravity
import android.view.View
import android.widget.*

open class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var state: TextView
    private lateinit var detail: TextView
    private lateinit var main: Button
    private lateinit var share: Button
    private var shareRequest: String? = null
    private lateinit var mark: Button
    private lateinit var finish: Button
    private lateinit var playback: Button
    private lateinit var settingsButton: Button
    private val graph by lazy { AppGraph.get(this) }
    private var lastStats = 0L
    private var deviceStats = ""
    private var lastScan = 0L
    private var fileSummary = ""
    private var latestFile: String? = null
    private val refresh = object : Runnable {
        override fun run() {
            if (!getSystemService(PowerManager::class.java).isInteractive) return
            render()
            handler.postDelayed(this, 1000)
        }
    }
    private val screenChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handler.removeCallbacks(refresh)
            if (intent.action == Intent.ACTION_SCREEN_ON) handler.post(refresh)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shareRequest = savedInstanceState?.getString("shareRequest")
        if (!graph.state.busy) graph.sessions.recoverAfterProcessDeath { graph.processExitEvidence() }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(34), dp(28), dp(34), dp(36))
        }
        val scroll = RotaryScrollView(this).apply { isFillViewport = true; addView(column) }
        setContentView(scroll)
        fun label(text: String, size: Float, color: Int): TextView = TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color); gravity = Gravity.CENTER
            column.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
        }
        label("KoeMemo", 15f, Color.rgb(126, 226, 198))
        state = label("准备记录", 13f, Color.LTGRAY)
        fun button(text: String, primary: Boolean = false, action: () -> Unit): Button = Button(this).apply {
            this.text = text; textSize = 14f; isAllCaps = false; minHeight = dp(48)
            setTextColor(if (primary) Color.rgb(8, 30, 27) else Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(23).toFloat()
                setColor(if (primary) Color.rgb(126, 226, 198) else Color.rgb(32, 42, 55))
            }
            column.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
            setOnClickListener { action() }
        }
        main = button("开始记录", true) {
            shareRequest = null
            if (graph.state.busy) send(RecordingCommand.PAUSE) else requestStart()
        }
        share = button("同意手机录音请求") {
            shareRequest = WatchLiveAudio.pending()
            if (shareRequest != null) requestStart()
        }
        mark = button("标记此刻") {
            send(RecordingCommand.MARK)
            Toast.makeText(this, "已标记时间点", Toast.LENGTH_SHORT).show()
        }
        finish = button("结束本次记录") {
            AlertDialog.Builder(this).setMessage("保存并结束本次记录？已有录音会保留。")
                .setPositiveButton("结束") { _, _ -> send(RecordingCommand.FINISH) }
                .setNegativeButton("取消", null).show()
        }
        finish.setCompoundDrawablesRelativeWithIntrinsicBounds(dev.watchmemory.R.drawable.ic_record_finish, 0, 0, 0)
        playback = button("试听最新片段") { playLatest() }
        settingsButton = button("设置") { startActivity(Intent(this, SettingsActivity::class.java)) }
        detail = label("", 11f, Color.LTGRAY).apply { setPadding(0, dp(10), 0, 0) }
    }
    private fun requestStart() {
        stopPlayback()
        val required = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) required.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = required.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 10)
        else startRecording()
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 10) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
            else {
                shareRequest = null
                Toast.makeText(this, "请允许麦克风权限后再开始", Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun startRecording() {
        try {
            val request = shareRequest
            shareRequest = null
            if (request != null) WatchLiveAudio.accept(this, request) else graph.controls.send(RecordingCommand.START)
        } catch (e: Exception) {
            Toast.makeText(this, "无法启动：${e.message}", Toast.LENGTH_LONG).show()
        }
    }
    private fun send(action: RecordingCommand) { graph.controls.send(action); render() }
    private fun render() {
        val active = graph.state.busy
        share.visibility = if (WatchLiveAudio.pending() != null) View.VISIBLE else View.GONE
        share.text = if (active) "将本次录音传到手机" else "开始录音并传到手机"
        settingsButton.isEnabled = !active
        val saved = graph.sessions.saved()
        val hasSession = saved.sessionId != null
        state.updateText(if (active) graph.state.status else saved.status)
        state.setTextColor(if (graph.state.muted && active) Color.rgb(255, 180, 110) else Color.LTGRAY)
        val first = WatchLiveAudio.current?.firstFrame ?: 0
        val elapsed = if (first > 0) android.text.format.DateUtils.formatElapsedTime((SystemClock.elapsedRealtime() - first) / 1000) else null
        val saving = graph.state.status == "正在保存…"
        val title = when {
            saving -> graph.state.status
            active -> elapsed ?: "准备录音"
            hasSession -> "继续记录"
            else -> "开始记录"
        }
        main.updateText(title)
        main.contentDescription = if (active && !saving) "暂停录音 · $title" else title
        val icon = when {
            active -> dev.watchmemory.R.drawable.ic_record_pause
            hasSession -> dev.watchmemory.R.drawable.ic_record_resume
            else -> dev.watchmemory.R.drawable.ic_record_start
        }
        if (main.tag != icon) {
            main.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            main.tag = icon
        }
        main.isEnabled = graph.state.status != "正在保存…"
        mark.visibility = if (active) View.VISIBLE else View.GONE
        mark.isEnabled = main.isEnabled
        finish.visibility = if (hasSession) View.VISIBLE else View.GONE
        finish.isEnabled = main.isEnabled
        playback.visibility = if (active) View.GONE else View.VISIBLE
        if (!active && SystemClock.elapsedRealtime() - lastScan > 5000) {
            val library = graph.sessions.library()
            latestFile = library.latestPath
            fileSummary = "${library.count} 个片段 · %.1f MB".format(library.bytes / 1_000_000.0)
            lastScan = SystemClock.elapsedRealtime()
        }
        if (deviceStats.isEmpty() || SystemClock.elapsedRealtime() - lastStats >= 30000) {
            val battery = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            deviceStats = UiText.deviceStats(battery, filesDir.usableSpace)
            lastStats = SystemClock.elapsedRealtime()
        }
        detail.updateText(deviceStats +
            if (active) "音量 %.0f dBFS".format(graph.state.db) else fileSummary)
        playback.isEnabled = latestFile != null
    }
    private fun TextView.updateText(value: String) {
        if (!android.text.TextUtils.equals(text, value)) text = value
    }

    private fun playLatest() {
        if (graph.playback.isPlaying) { stopPlayback(); return }
        val file = latestFile ?: return
        playback.text = "停止试听"
        graph.playback.play(file) { error ->
            playback.text = "试听最新片段"
            if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        }
    }
    private fun stopPlayback() { graph.playback.stop(); if (::playback.isInitialized) playback.text = "试听最新片段" }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onResume() {
        super.onResume()
        registerReceiver(screenChanges, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        handler.post(refresh)
    }
    override fun onPause() {
        unregisterReceiver(screenChanges)
        handler.removeCallbacks(refresh)
        stopPlayback()
        super.onPause()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("shareRequest", shareRequest)
    }
}
