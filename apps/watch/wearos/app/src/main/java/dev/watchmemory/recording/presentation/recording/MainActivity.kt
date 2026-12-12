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
    private lateinit var clock: TextView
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
        if (!graph.state.busy) {
            graph.sessions.recoverAfterProcessDeath { graph.processExitEvidence() }
            Thread({ graph.repository.recoverTails { !graph.state.busy } }, "KoeMemoRecovery").start()
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(WatchUi.Bg)
            setPadding(dp(24), dp(22), dp(24), dp(36))
        }
        val scroll = RotaryScrollView(this).apply { isFillViewport = true; addView(column) }
        setContentView(scroll)

        stateBadge = WatchUi.statusBadge(this, "准备记录", WatchUi.TextSecondary, WatchUi.Surface, WatchUi.Border)
        column.addView(stateBadge, LinearLayout.LayoutParams(-2, -2))

        clock = TextView(this).apply {
            textSize = 29f
            letterSpacing = -0.015f
            if (resources.configuration.screenHeightDp >= 220) setPadding(0, dp(4), 0, dp(6))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            setTextColor(WatchUi.TextPrimary)
            visibility = View.GONE
            gravity = Gravity.CENTER
        }
        column.addView(clock, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })

        levelMeter = LevelMeterView(this)
        levelText = TextView(this).apply {
            text = "-- dBFS"
            textSize = 11f
            fontFeatureSettings = "tnum"
            setTextColor(WatchUi.TextSecondary)
            gravity = Gravity.CENTER
        }
        levelBox = WatchUi.card(this, WatchUi.Surface, WatchUi.Border).apply {
            visibility = View.GONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(levelMeter, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
            addView(levelText, LinearLayout.LayoutParams(-1, -2))
        }

        fun addButton(text: String, tone: WatchUi.ButtonTone, action: () -> Unit): Button =
            WatchUi.button(this, text, tone, action).also {
                column.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        column.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        main = WatchUi.button(this, "开始记录", WatchUi.ButtonTone.RECORD) {
            main.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            shareRequest = null
            if (graph.state.busy) send(RecordingCommand.PAUSE) else requestStart()
        }
        share = addButton("同意手机录音请求", WatchUi.ButtonTone.ACCENT) {
            shareRequest = WatchLiveAudio.pending()
            if (shareRequest != null) requestStart()
        }
        mark = WatchUi.button(this, "标记", WatchUi.ButtonTone.ACCENT) {
            mark.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            send(RecordingCommand.MARK)
            Toast.makeText(this, "已标记时间点", Toast.LENGTH_SHORT).show()
        }
        mark.contentDescription = "标记此刻"
        for (control in listOf(main, mark)) {
            control.minWidth = 0
            control.minimumWidth = 0
            control.setPadding(dp(6), dp(8), dp(6), dp(8))
            actions.addView(control, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (control == mark) marginStart = dp(6)
            })
        }
        column.addView(levelBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        finish = addButton("结束本次记录", WatchUi.ButtonTone.DANGER) {
            AlertDialog.Builder(this).setTitle("结束记录")
                .setMessage("保存并结束本次记录？已有录音会保留。")
                .setPositiveButton("结束") { _, _ -> send(RecordingCommand.FINISH) }
                .setNegativeButton("取消", null).show()
        }
        finish.iconLabel(dev.watchmemory.R.drawable.ic_record_finish, "结束本次记录")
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

        val saving = active && graph.state.status == "正在保存…"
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
                "recording" -> Triple(WatchUi.Coral, WatchUi.CoralSoft, WatchUi.Coral)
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

        val elapsed = UiText.recordingSeconds(active && !saving, graph.state.frames, graph.state.startedAt,
            SystemClock.elapsedRealtime())
        clock.visibility = if (active && !saving) View.VISIBLE else View.GONE
        levelBox.visibility = clock.visibility
        if (elapsed != null) {
            clock.updateText(DateUtils.formatElapsedTime(elapsed))
            levelMeter.updateDb(graph.state.db)
            levelText.updateText("收音电平 %.0f dBFS".format(graph.state.db))
        } else if (active && !saving) {
            clock.updateText("--:--")
            levelMeter.updateDb(-90.0)
            levelText.updateText("-- dBFS")
        }

        val title = when {
            saving -> graph.state.status
            active -> "暂停"
            hasSession -> "继续记录"
            else -> "开始记录"
        }
        val icon = when {
            saving -> 0
            active -> dev.watchmemory.R.drawable.ic_record_pause
            hasSession -> dev.watchmemory.R.drawable.ic_record_resume
            else -> dev.watchmemory.R.drawable.ic_record_start
        }
        if (main.tag != icon) {
            main.tag = icon
            WatchUi.applyButtonTone(main, if (active) WatchUi.ButtonTone.SECONDARY else WatchUi.ButtonTone.RECORD)
            main.iconLabel(icon, title)
            if (active && !saving) main.contentDescription = "暂停录音"
        }
        main.isEnabled = !saving
        main.alpha = if (main.isEnabled) 1f else 0.45f
        mark.visibility = if (active && !saving) View.VISIBLE else View.GONE
        mark.isEnabled = main.isEnabled
        finish.visibility = if (hasSession) View.VISIBLE else View.GONE
        finish.isEnabled = main.isEnabled
        finish.alpha = if (finish.isEnabled) 1f else 0.45f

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
        playback.visibility = if (!active && latestFile != null) View.VISIBLE else View.GONE
    }

    // Keep the icon next to its label even when the pill spans the full watch face.
    private fun Button.iconLabel(icon: Int, label: String) {
        contentDescription = label
        if (icon == 0) {
            text = label
            return
        }
        val glyph = requireNotNull(context.getDrawable(icon)).mutate().apply {
            setTint(currentTextColor)
            setBounds(0, 0, intrinsicWidth, intrinsicHeight)
        }
        text = android.text.SpannableString("\uFFFC\u00A0$label").apply {
            setSpan(android.text.style.ImageSpan(glyph, android.text.style.DynamicDrawableSpan.ALIGN_CENTER),
                0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun TextView.updateText(value: String) {
        if (!android.text.TextUtils.equals(text, value)) text = value
    }

    private fun playLatest() {
        if (graph.playback.isPlaying) { stopPlayback(); return }
        val file = latestFile ?: return
        playback.text = "停止试听"
        WatchUi.applyButtonTone(playback, WatchUi.ButtonTone.ACCENT)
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
