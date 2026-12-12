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
import android.os.*
import android.text.format.DateUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.*

open class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var statusLabel: TextView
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
    private lateinit var focusArea: LinearLayout
    private lateinit var moreActions: LinearLayout
    private var featured: Button? = null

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
            val side = (resources.displayMetrics.widthPixels * 0.115f).toInt()
            setPadding(side, 0, side, dp(36))
        }
        val scroll = RotaryScrollView(this).apply { isFillViewport = true; addView(column) }
        setContentView(scroll)

        // Keep the recording state and primary controls together on a round face.
        // This is a minimum, so larger system fonts can still scroll naturally.
        focusArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(resources.configuration.screenHeightDp)
            setPadding(0, dp(20), 0, dp(16))
        }
        column.addView(focusArea, LinearLayout.LayoutParams(-1, -2))
        statusLabel = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), dp(4))
            isAccessibilityHeading = true
        }
        focusArea.addView(statusLabel, LinearLayout.LayoutParams(-1, -2))

        clock = TextView(this).apply {
            setAutoSizeTextTypeUniformWithConfiguration(18, 36, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            maxLines = 1
            letterSpacing = -0.02f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            setTextColor(WatchUi.TextPrimary)
            visibility = View.GONE
            gravity = Gravity.CENTER
        }
        focusArea.addView(clock, LinearLayout.LayoutParams(-1, dp(50)))

        levelMeter = LevelMeterView(this)
        levelText = TextView(this).apply {
            text = "-- dBFS"
            textSize = 11f
            fontFeatureSettings = "tnum"
            setTextColor(WatchUi.TextSecondary)
            gravity = Gravity.CENTER
        }
        levelBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(20), dp(6), dp(20), dp(8))
            addView(levelMeter, LinearLayout.LayoutParams(-1, dp(5)).apply { bottomMargin = dp(5) })
            addView(levelText, LinearLayout.LayoutParams(-1, -2))
        }

        moreActions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(moreActions, LinearLayout.LayoutParams(-1, -2))
        fun addButton(text: String, tone: WatchUi.ButtonTone, action: () -> Unit): Button =
            WatchUi.button(this, text, tone, action).also {
                moreActions.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        focusArea.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        main = WatchUi.button(this, "开始记录", WatchUi.ButtonTone.RECORD) {
            main.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            shareRequest = null
            if (graph.state.busy) send(RecordingCommand.PAUSE) else requestStart()
        }
        share = WatchUi.button(this, "同意手机录音请求", WatchUi.ButtonTone.ACCENT) {
            shareRequest = WatchLiveAudio.pending()
            if (shareRequest != null) requestStart()
        }
        focusArea.addView(share, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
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
        focusArea.addView(levelBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        finish = addButton("结束本次记录", WatchUi.ButtonTone.DANGER) {
            confirmFinish()
        }
        finish.iconLabel(dev.watchmemory.R.drawable.ic_record_finish, "结束本次记录")
        playback = addButton("试听最新片段", WatchUi.ButtonTone.SECONDARY) { playLatest() }
        settingsButton = addButton("设置", WatchUi.ButtonTone.SECONDARY) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        detail = TextView(this).apply {
            textSize = 12f
            setTextColor(WatchUi.TextSecondary)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.15f)
        }
        column.addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
    }

    private fun confirmFinish() {
        val dialog = Dialog(this, android.R.style.Theme_Material_NoActionBar)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(WatchUi.Bg)
            setPadding(dp(22), dp(24), dp(22), dp(24))
            addView(TextView(context).apply {
                text = "保存并结束记录？"
                textSize = 16f
                isAccessibilityHeading = true
                gravity = Gravity.CENTER
                setTextColor(WatchUi.TextPrimary)
            })
            addView(TextView(context).apply {
                text = "已有录音会保留"
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(WatchUi.TextSecondary)
                setPadding(0, dp(5), 0, dp(14))
            })
            val actions = LinearLayout(context)
            val cancel = WatchUi.button(context, "取消", WatchUi.ButtonTone.SECONDARY) { dialog.cancel() }
            val end = WatchUi.button(context, "结束", WatchUi.ButtonTone.DANGER) {
                dialog.dismiss()
                send(RecordingCommand.FINISH)
            }
            for (button in listOf(cancel, end)) {
                button.minWidth = 0
                button.minimumWidth = 0
                button.setPadding(dp(4), dp(8), dp(4), dp(8))
                actions.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (button === end) marginStart = dp(6)
                })
            }
            addView(actions, LinearLayout.LayoutParams(-1, -2))
        }
        dialog.setContentView(RotaryScrollView(this).apply { isFillViewport = true; addView(content) })
        dialog.show()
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
        statusLabel.updateText(statusText)

        val saving = active && graph.state.status == "正在保存…"
        val statusColor = when {
            active && (graph.state.muted || statusText.contains("静音")) -> WatchUi.Amber
            saving -> WatchUi.TextPrimary
            active -> WatchUi.Coral
            else -> WatchUi.TextSecondary
        }
        if (statusLabel.currentTextColor != statusColor) statusLabel.setTextColor(statusColor)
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
        // The next action depends on the state. Never cut a third button across
        // the lower arc, and keep the same button instances when changing state.
        val next = when {
            active -> null
            hasSession -> finish
            latestFile != null -> playback
            else -> settingsButton
        }
        if (featured !== next) {
            featured?.let { focusArea.removeView(it) }
            moreActions.removeAllViews()
            next?.let { focusArea.addView(it) }
            for (button in listOf(finish, playback, settingsButton)) {
                if (button !== next) moreActions.addView(button)
            }
            featured = next
        }
    }

    // Keep the icon next to its label even when the pill spans the full watch face.
    private fun Button.iconLabel(icon: Int, label: String) {
        contentDescription = label
        if (icon == 0) {
            text = label
            return
        }
        val glyph = requireNotNull(context.getDrawable(icon)).mutate().apply {
            setTint(if (icon == dev.watchmemory.R.drawable.ic_record_start) WatchUi.Coral else currentTextColor)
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
