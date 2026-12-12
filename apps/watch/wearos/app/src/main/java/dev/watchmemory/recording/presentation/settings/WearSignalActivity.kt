package dev.watchmemory.recording.presentation.settings

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import dev.watchmemory.bootstrap.AppGraph
import dev.watchmemory.recording.application.WearStartCandidate
import io.github.bardielz.fieldsignalkit.devices.WearSample
import io.github.bardielz.fieldsignalkit.devices.WearSignalSource
import io.github.bardielz.fieldsignalkit.devices.WearSubscription
import dev.watchmemory.recording.presentation.RotaryScrollView
import dev.watchmemory.recording.presentation.WatchUi
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Foreground comparison session. Only the standard sensor has documented on/off semantics. */
class WearSignalActivity : Activity() {
    private val status by lazy {
        TextView(this).apply {
            textSize = 12.5f
            setTextColor(WatchUi.TextPrimary)
            setLineSpacing(0f, 1.35f)
            gravity = Gravity.CENTER
        }
    }
    private val countBadge by lazy {
        WatchUi.statusBadge(this, "候选启动：0 次", WatchUi.Accent, WatchUi.AccentSoft, WatchUi.Accent)
    }
    private val latest = linkedMapOf<String, String>()
    private val subscriptions = mutableListOf<WearSubscription.Active>()
    private var count = 0
    private var loggingFailed = false
    private var active = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = { v: Int -> WatchUi.dp(this, v) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(26), dp(26), dp(26), dp(36))
        }
        content.addView(TextView(this).apply {
            text = "佩戴触发对照"
            textSize = 15f
            setTextColor(WatchUi.TextPrimary)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        content.addView(countBadge, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(10) })
        val card = WatchUi.card(this).apply {
            addView(status, LinearLayout.LayoutParams(-1, -2))
        }
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        content.addView(WatchUi.caption(this, "仅记录信号，离开页面自动结束", centered = true),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        content.addView(WatchUi.button(this, "返回", WatchUi.ButtonTone.SECONDARY) { finish() },
            LinearLayout.LayoutParams(-1, -2))
        setContentView(RotaryScrollView(this).apply { isFillViewport = true; addView(content) })
    }

    override fun onResume() {
        super.onResume()
        val graph = AppGraph.get(this)
        if (!graph.settings.experimentsEnabled || graph.state.busy) { finish(); return }
        active = true
        count = 0
        latest.clear()
        for (source in graph.wearSignals) {
            val candidate = WearStartCandidate(source.reportsOffOn)
            when (val subscription = source.listen { sample -> observe(source, candidate, sample) }) {
                WearSubscription.Missing -> latest[source.label] = "无此传感器"
                WearSubscription.Rejected -> latest[source.label] = "注册被拒"
                is WearSubscription.Active -> {
                    subscriptions.add(subscription)
                    latest.putIfAbsent(source.label, "等待事件")
                }
            }
        }
        record(JSONObject().put("event", "session_start").put("sources", JSONObject(latest as Map<*, *>)))
        render()
    }

    private fun observe(source: WearSignalSource, candidate: WearStartCandidate, sample: WearSample) {
        if (!active) return
        val value = sample.raw
        val triggered = candidate.observe(value)
        if (triggered) count++
        latest[source.label] = if (source.reportsOffOn) when (value) {
            1f -> "已佩戴"; 0f -> "已摘下"; else -> "未知 ($value)"
        } else "原始值 $value"
        record(JSONObject().put("event", "wear_signal").put("type", sample.type)
            .put("value", value.toDouble()).put("sensor_elapsed_ns", sample.elapsedNs).put("start_candidate", triggered))
        render()
    }

    private fun render() {
        countBadge.text = "候选启动：$count 次"
        status.text = latest.entries.joinToString("\n") { "${it.key}：${it.value}" } +
            if (loggingFailed) "\n\n日志写入失败" else ""
    }

    private fun record(row: JSONObject) {
        row.put("wall_ms", System.currentTimeMillis()).put("elapsed_ns", SystemClock.elapsedRealtimeNanos())
        try {
            val dir = File(filesDir, "diagnostics")
            dir.mkdirs()
            File(dir, "wear-signals.jsonl").appendText(row.toString() + "\n")
        } catch (e: IOException) {
            loggingFailed = true
            Log.w("KoeMemoWear", "Could not save signal", e)
        }
    }

    override fun onPause() {
        if (active) {
            active = false
            subscriptions.forEach { it.stop() }
            subscriptions.clear()
            record(JSONObject().put("event", "session_end"))
        }
        super.onPause()
    }
}
