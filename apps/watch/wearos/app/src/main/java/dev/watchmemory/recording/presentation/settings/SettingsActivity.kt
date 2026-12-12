package dev.watchmemory.recording.presentation.settings

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import dev.watchmemory.bootstrap.AppGraph
import io.github.bardielz.fieldsignalkit.devices.ProbeResult
import dev.watchmemory.recording.application.RecordingSettings
import dev.watchmemory.recording.domain.ExperimentPolicy
import dev.watchmemory.recording.domain.RecordingEncoding
import dev.watchmemory.recording.domain.RecordingSource
import io.github.bardielz.fieldsignalkit.android.sensors.RecordingSensors
import dev.watchmemory.recording.presentation.RotaryScrollView
import dev.watchmemory.recording.presentation.WatchUi

open class SettingsActivity : Activity() {
    private lateinit var settings: RecordingSettings
    private val graph by lazy { AppGraph.get(this) }
    private var probing = false
    private var scroll: ScrollView? = null
    private val controls = mutableMapOf<String, View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = graph.settings
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val accessibilityFocus = controls.entries.firstOrNull { it.value.isAccessibilityFocused }?.key
        val inputFocus = controls.entries.firstOrNull { it.value.isFocused }?.key
        controls.clear()
        val position = scroll?.scrollY ?: 0
        val busy = graph.state.busy

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(24), dp(22), dp(40))
        }
        scroll = RotaryScrollView(this).apply { addView(column) }
        setContentView(scroll)
        val page = scroll ?: return

        column.addView(TextView(this).apply {
            text = "设置"
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(WatchUi.TextPrimary)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        if (busy) {
            column.addView(WatchUi.statusBadge(this, "录音中 · 仅可查看", WatchUi.Amber, WatchUi.AmberSoft, WatchUi.Amber),
                LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(10) })
        }

        fun addCard(title: String? = null, content: LinearLayout.() -> Unit) {
            if (title != null) {
                column.addView(WatchUi.sectionTitle(this, title), LinearLayout.LayoutParams(-1, -2))
            }
            val card = WatchUi.card(this).apply(content)
            column.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        fun LinearLayout.addSwitch(
            key: String,
            title: String,
            checked: Boolean,
            enabled: Boolean = !busy,
            note: String? = null,
            onChange: (Boolean) -> Unit
        ): Switch {
            val sw = Switch(this@SettingsActivity).apply {
                controls[key] = this
                text = title
                textSize = 13.5f
                setTextColor(if (enabled) WatchUi.TextPrimary else WatchUi.TextMuted)
                isChecked = checked
                isEnabled = enabled
                setOnCheckedChangeListener { _, value -> change { onChange(value) } }
            }
            addView(sw, LinearLayout.LayoutParams(-1, -2))
            if (note != null) {
                addView(WatchUi.caption(this@SettingsActivity, note),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(4) })
            }
            return sw
        }

        addCard("基础录音") {
            addSwitch(
                key = "noise_suppression",
                title = "系统降噪",
                checked = settings.noiseSuppression,
                note = "下次录音生效；不支持时照常录音，UNPROCESSED 保留原始输入。"
            ) { settings.setNoiseSuppression(it) }
        }

        addCard("实验功能") {
            addSwitch(
                key = "experiments",
                title = "启用实验功能",
                checked = settings.experimentsEnabled,
                note = if (busy) "请先暂停录音再修改设置。" else "默认关闭；关闭后使用 MIC / 16 kHz / AAC 48 kbps。"
            ) { settings.setExperiments(it) }
        }

        if (settings.experimentsEnabled) {
            addCard("音源与采集") {
                addView(WatchUi.caption(this@SettingsActivity, "录音音源（每次启用一种）"))
                val sources = RadioGroup(this@SettingsActivity).apply { orientation = RadioGroup.VERTICAL }
                addView(sources, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })
                RecordingSource.entries.forEach { source ->
                    val supported = source != RecordingSource.UNPROCESSED || settings.rawSupported
                    val radio = RadioButton(this@SettingsActivity).apply {
                        id = View.generateViewId()
                        text = source.name + if (supported) "" else "（系统未声明支持）"
                        textSize = 12f
                        setTextColor(if (!busy && supported) WatchUi.TextPrimary else WatchUi.TextMuted)
                        isEnabled = !busy && supported
                        controls["source:$source"] = this
                        sources.addView(this)
                        isChecked = source.name == settings.selectedSource
                    }
                    radio.setOnClickListener { change { settings.setSource(source) } }
                }

                addView(WatchUi.caption(this@SettingsActivity, "采样率"))
                val rates = RadioGroup(this@SettingsActivity).apply { orientation = RadioGroup.VERTICAL }
                addView(rates, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })
                ExperimentPolicy.sampleRates.forEach { rate ->
                    val radio = RadioButton(this@SettingsActivity).apply {
                        id = View.generateViewId()
                        text = "${rate / 1000} kHz"
                        textSize = 12.5f
                        setTextColor(if (!busy) WatchUi.TextPrimary else WatchUi.TextMuted)
                        isEnabled = !busy
                        controls["rate:$rate"] = this
                        rates.addView(this)
                        isChecked = rate == settings.selectedSampleRate
                    }
                    radio.setOnClickListener { change { settings.setSampleRate(rate) } }
                }

                addView(WatchUi.caption(this@SettingsActivity, "录音后端"))
                val backends = RadioGroup(this@SettingsActivity).apply { orientation = RadioGroup.VERTICAL }
                addView(backends, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                val selected = settings.requiredBackend
                val available = graph.captureBackends.availableIds(settings.configuration())
                (listOf(null) + available + listOfNotNull(selected)).distinct().forEach { id ->
                    val enabled = !busy && (id == null || id in available)
                    val option = RadioButton(this@SettingsActivity).apply {
                        this.id = View.generateViewId()
                        text = id ?: "自动选择"
                        textSize = 12.5f
                        setTextColor(if (enabled) WatchUi.TextPrimary else WatchUi.TextMuted)
                        isEnabled = enabled
                        controls["backend:${id ?: ""}"] = this
                        backends.addView(this)
                        isChecked = selected == id
                    }
                    option.setOnClickListener { change { settings.setBackend(id) } }
                }
            }

            addCard("编码与缓冲") {
                addView(WatchUi.caption(this@SettingsActivity, "编码格式"))
                val encodings = RadioGroup(this@SettingsActivity).apply { orientation = RadioGroup.VERTICAL }
                addView(encodings, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })
                RecordingEncoding.entries.forEach { encoding ->
                    val radio = RadioButton(this@SettingsActivity).apply {
                        id = View.generateViewId()
                        text = if (encoding == RecordingEncoding.AAC) "AAC-LC (.aac)" else "Opus (.ogg)"
                        textSize = 12.5f
                        setTextColor(if (!busy) WatchUi.TextPrimary else WatchUi.TextMuted)
                        controls["encoding:$encoding"] = this
                        isEnabled = !busy
                        encodings.addView(this)
                        isChecked = encoding == settings.selectedEncoding
                    }
                    radio.setOnClickListener { change { settings.setEncoding(encoding) } }
                }

                addView(WatchUi.caption(this@SettingsActivity, "目标码率"))
                val bitrates = RadioGroup(this@SettingsActivity).apply { orientation = RadioGroup.VERTICAL }
                addView(bitrates, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })
                settings.selectedEncoding.rates.forEach { bitrate ->
                    val radio = RadioButton(this@SettingsActivity).apply {
                        id = View.generateViewId()
                        text = "${bitrate / 1000} kbps"
                        textSize = 12.5f
                        setTextColor(if (!busy) WatchUi.TextPrimary else WatchUi.TextMuted)
                        controls["bitrate:$bitrate"] = this
                        isEnabled = !busy
                        bitrates.addView(this)
                        isChecked = bitrate == settings.selectedBitrate
                    }
                    radio.setOnClickListener { change { settings.setBitrate(bitrate) } }
                }

                addSwitch("direct_pcm", "PCM 直读编码器", settings.selectedDirectPcm, !busy) { settings.setDirectPcm(it) }
                addSwitch(
                    "reuse_ogg",
                    "复用 Ogg 缓冲（Opus）",
                    settings.selectedReuseOgg,
                    !busy && settings.selectedEncoding == RecordingEncoding.OPUS,
                    note = "Opus 播放时间基准为 48 kHz，与采集采样率分别记录。"
                ) { settings.setReuseOgg(it) }
            }

            addCard("智能静音与传感") {
                addSwitch(
                    "quietGate",
                    "静音时暂停写入",
                    settings.selectedQuietGate,
                    note = "安静约 10 秒后暂停写入，恢复时补回前 1 秒。"
                ) { settings.setQuietGate(it) }

                addSwitch(
                    "voice_probability",
                    "用人声概率判断静音",
                    settings.selectedVoiceProbability,
                    !busy && settings.selectedQuietGate,
                    note = if (settings.selectedVoiceProbability && settings.selectedQuietGate) "人声概率达到 60% 时恢复。" else null
                ) { settings.setVoiceProbability(it) }

                val hasHeart = packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HEART_RATE)
                val sensorNote = when {
                    !hasHeart -> "此表未声明心率传感器，可记录三轴加速度。"
                    checkSelfPermission(RecordingSensors.heartPermission) != PackageManager.PERMISSION_GRANTED ->
                        "心率需要授权。仅记录运动也可以继续录音。"
                    else -> "开启后随录音记录三轴加速度和心率；同步时分享每 15 秒活动摘要。"
                }
                addSwitch(
                    "sensor_timeline",
                    "录音时记录运动和心率",
                    settings.selectedSensorTimeline,
                    note = sensorNote
                ) { enabled ->
                    settings.setSensorTimeline(enabled)
                    if (enabled && hasHeart && checkSelfPermission(RecordingSensors.heartPermission) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(RecordingSensors.heartPermission), 42)
                    }
                }

                val wearBtn = WatchUi.button(this@SettingsActivity, "佩戴触发对照", WatchUi.ButtonTone.SECONDARY) {
                    startActivity(Intent(this@SettingsActivity, WearSignalActivity::class.java))
                }.apply {
                    controls["wear"] = this
                    isEnabled = !busy
                    alpha = if (isEnabled) 1f else 0.45f
                }
                addView(wearBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }

            addCard("性能与诊断") {
                addSwitch(
                    "diagnostics",
                    "性能与耗电统计",
                    settings.selectedDiagnostics,
                    note = "采集录音性能与同步耗电统计，下次录音或同步生效。"
                ) { settings.setDiagnostics(it) }

                for (probe in graph.performanceProbes) {
                    val probeBtn = WatchUi.button(
                        this@SettingsActivity,
                        if (probing) "正在探测…" else probe.title,
                        WatchUi.ButtonTone.SECONDARY
                    ) {
                        probing = true
                        render()
                        Thread({
                            probe.run()
                            runOnUiThread {
                                probing = false
                                if (!isDestroyed && !isFinishing) render()
                            }
                        }, "performance-probe").start()
                    }.apply {
                        isEnabled = !probing && probe.result == null && !busy
                        alpha = if (isEnabled) 1f else 0.45f
                    }
                    addView(probeBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                    probe.result?.let { result ->
                        val text = when (result) {
                            is ProbeResult.Ready -> listOfNotNull("初始化成功", result.version).joinToString(" · ")
                            ProbeResult.Unavailable -> "当前构建未包含此 SDK"
                            ProbeResult.Rejected -> "初始化返回 false"
                            is ProbeResult.Failed -> "初始化异常 · ${result.reason}"
                        }
                        addView(WatchUi.caption(this@SettingsActivity, text),
                            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                    }
                }
            }
        }

        addCard("同步与记录") {
            val historyBtn = WatchUi.button(this@SettingsActivity, "查看同步统计", WatchUi.ButtonTone.SECONDARY) {
                startActivity(Intent(this@SettingsActivity, SyncHistoryActivity::class.java))
            }.apply { controls["history"] = this }
            addView(historyBtn, LinearLayout.LayoutParams(-1, -2))
        }

        val backBtn = WatchUi.button(this, "返回", WatchUi.ButtonTone.PRIMARY) { finish() }
            .apply { controls["back"] = this }
        column.addView(backBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        page.post {
            if (scroll !== page || isFinishing) return@post
            page.scrollTo(0, position)
            controls[inputFocus]?.takeIf { it.isShown && it.isEnabled }?.requestFocus()
            controls[accessibilityFocus]?.takeIf { it.isShown && it.isEnabled }
                ?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
    }

    private fun change(action: () -> Unit) {
        try { action() } catch (e: IllegalStateException) {
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
        }
        render()
    }

    private fun dp(value: Int) = WatchUi.dp(this, value)
}
