package dev.watchmemory.recording.presentation.recording

import dev.watchmemory.recording.presentation.LevelMeterView
import dev.watchmemory.recording.presentation.RotaryScrollView
import dev.watchmemory.recording.presentation.WatchUi
import dev.watchmemory.bootstrap.AppGraph
import dev.watchmemory.SettingsActivity
import dev.watchmemory.recording.application.RecordingCommand
import dev.watchmemory.transfer.infrastructure.WatchLiveAudio
import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.text.format.DateUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.*

open class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var stateBadge: TextView
    private lateinit var levelBox: LinearLayout
    private lateinit var levelMeter: LevelMeterView
    private lateinit var levelText: TextView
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
    private var lastBadgeKey = ""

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
            setPadding(dp(26), dp(24), dp(26), dp(36))
        }
        val scroll = RotaryScrollView(this).apply { isFillViewport = true; addView(column) }
        setContentView(scroll)

        column.addView(TextView(this).apply {
            text = "KOEMEMO"
            textSize = 11f
            letterSpacing = 0.14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(WatchUi.Mint)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        stateBadge = WatchUi.statusBadge(this, "准备记录", WatchUi.TextSecondary, WatchUi.Surface, WatchUi.Border)
        column.addView(stateBadge, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(10) })

        levelMeter = LevelMeterView(this)
        levelText = TextView(this).apply {
            text = "-- dBFS"
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(WatchUi.TextSecondary)
            gravity = Gravity.CENTER
        }
        levelBox = WatchUi.card(this, WatchUi.Surface, WatchUi.Border).apply {
            visibility = View.GONE
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(levelMeter, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
            addView(levelText, LinearLayout.LayoutParams(-1, -2))
        }
        column.addView(levelBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        fun addButton(text: String, tone: WatchUi.ButtonTone, action: () -> Unit): Button =
            WatchUi.button(this, text, tone, action).also {
                column.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }

        main = addButton("开始记录", WatchUi.ButtonTone.PRIMARY) {
            main.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            shareRequest = null
            if (graph.state.busy) send(RecordingCommand.PAUSE) else requestStart()
        }
        share = addButton("同意手机录音请求", WatchUi.ButtonTone.ACTIVE_MINT) {
            shareRequest = WatchLiveAudio.pending()
            if (shareRequest != null) requestStart()
        }
        mark = addButton("标记此刻", WatchUi.ButtonTone.ACTIVE_MINT) {
            mark.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            send(RecordingCommand.MARK)
            Toast.makeText(this, "已标记时间点", Toast.LENGTH_SHORT).show()
        }
        finish = addButton("结束本次记录", WatchUi.ButtonTone.DANGER) {
            AlertDialog.Builder(this).setTitle("结束记录")
                .setMessage("保存并结束本次记录？已有录音会保留。")
                .setPositiveButton("结束") { _, _ -> send(RecordingCommand.FINISH) }
                .setNegativeButton("取消", null).show()
        }
        finish.setCompoundDrawablesRelativeWithIntrinsicBounds(dev.watchmemory.R.drawable.ic_record_finish, 0, 0, 0)
        playback = addButton("试听最新片段", WatchUi.ButtonTone.SECONDARY) { playLatest() }
        settingsButton = addButton("设置", WatchUi.ButtonTone.SECONDARY) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        val infoCard = WatchUi.card(this, WatchUi.Surface, WatchUi.Border).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        detail = TextView(this).apply {
            textSize = 11f
            setTextColor(WatchUi.TextSecondary)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
        }
        infoCard.addView(detail, LinearLayout.LayoutParams(-1, -2))
        column.addView(infoCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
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
        settingsButton.alpha = if (settingsButton.isEnabled) 1f else 0.45f
        val saved = graph.sessions.saved()
        val hasSession = saved.sessionId != null
        val statusText = if (active) graph.state.status else saved.status
        stateBadge.updateText(statusText)

        val saving = graph.state.status == "正在保存…"
        val badgeTone = when {
            active && graph.state.muted -> "amber"
            active && statusText.contains("静音") -> "amber"
            active && saving -> "saving"
            active -> "recording"
            else -> "idle"
        }
        if (badgeTone != lastBadgeKey) {
            lastBadgeKey = badgeTone
            val (fg, bg, stroke) = when (badgeTone) {
                "recording" -> Triple(WatchUi.Mint, WatchUi.MintSoft, WatchUi.Mint)
                "amber" -> Triple(WatchUi.Amber, WatchUi.AmberSoft, WatchUi.Amber)
                "saving" -> Triple(WatchUi.TextPrimary, WatchUi.SurfaceElevated, WatchUi.Border)
                else -> Triple(WatchUi.TextSecondary, WatchUi.Surface, WatchUi.Border)
            }
            stateBadge.setTextColor(fg)
            stateBadge.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(bg)
                setStroke(dp(1), stroke)
            }
        }

        levelBox.visibility = if (active) View.VISIBLE else View.GONE
        if (active) {
            levelMeter.updateDb(graph.state.db)
            levelText.updateText("收音电平 %.0f dBFS".format(graph.state.db))
        }

        val first = WatchLiveAudio.current?.firstFrame ?: 0
        val elapsed = if (first > 0) DateUtils.formatElapsedTime((SystemClock.elapsedRealtime() - first) / 1000) else null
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
            WatchUi.applyButtonTone(main, if (active) WatchUi.ButtonTone.SECONDARY else WatchUi.ButtonTone.PRIMARY)
        }
        main.isEnabled = !saving
        main.alpha = if (main.isEnabled) 1f else 0.45f
        mark.visibility = if (active) View.VISIBLE else View.GONE
        mark.isEnabled = main.isEnabled
        finish.visibility = if (hasSession) View.VISIBLE else View.GONE
        finish.isEnabled = main.isEnabled
        finish.alpha = if (finish.isEnabled) 1f else 0.45f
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
            if (active) "实时收音监测中" else fileSummary)
        playback.isEnabled = latestFile != null
        playback.alpha = if (playback.isEnabled) 1f else 0.45f
    }

    private fun TextView.updateText(value: String) {
        if (!android.text.TextUtils.equals(text, value)) text = value
    }

    private fun playLatest() {
        if (graph.playback.isPlaying) { stopPlayback(); return }
        val file = latestFile ?: return
        playback.text = "停止试听"
        WatchUi.applyButtonTone(playback, WatchUi.ButtonTone.ACTIVE_MINT)
        graph.playback.play(file) { error ->
            playback.text = "试听最新片段"
            WatchUi.applyButtonTone(playback, WatchUi.ButtonTone.SECONDARY)
            if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        }
    }

    private fun stopPlayback() {
        graph.playback.stop()
        if (::playback.isInitialized) {
            playback.text = "试听最新片段"
            WatchUi.applyButtonTone(playback, WatchUi.ButtonTone.SECONDARY)
        }
    }

    private fun dp(value: Int) = WatchUi.dp(this, value)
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
