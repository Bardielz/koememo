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
import dev.watchmemory.recording.application.WearSignalEvent
import dev.watchmemory.recording.application.WearSignalListener
import dev.watchmemory.recording.application.WearSignalSession
import dev.watchmemory.recording.presentation.RotaryScrollView
import dev.watchmemory.recording.presentation.WatchUi
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Foreground comparison session. Only the standard sensor has documented on/off semantics. */
class WearSignalActivity : Activity(), WearSignalListener {
    private val status by lazy {
        TextView(this).apply {
            textSize = 12.5f
            setTextColor(WatchUi.TextPrimary)
            setLineSpacing(0f, 1.35f)
            gravity = Gravity.CENTER
        }
    }
    private val countBadge by lazy {
        WatchUi.statusBadge(this, "候选启动：0 次", WatchUi.Mint, WatchUi.MintSoft, WatchUi.Mint)
    }
    private val latest = linkedMapOf<String, String>()
    private var candidate = WearStartCandidate()
    private var count = 0
    private var loggingFailed = false
    private var session: WearSignalSession? = null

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
        candidate = WearStartCandidate()
        count = 0
        latest.clear()
        session = graph.wearSignals.open(this).also { latest.putAll(it.statuses) }
        record(JSONObject().put("event", "session_start").put("sources", JSONObject(latest as Map<*, *>)))
        render()
    }

    override fun onSignal(event: WearSignalEvent) {
        if (session == null) return
        val triggered = event.standard && candidate.observe(event.value)
        if (triggered) count++
        latest[event.source] = if (event.standard) when (event.value) {
            1f -> "已佩戴"; 0f -> "已摘下"; else -> "未知 (${event.value})"
        } else "原始值 ${event.value}"
        record(JSONObject().put("event", "wear_signal").put("type", event.type)
            .put("value", event.value.toDouble()).put("sensor_elapsed_ns", event.sensorElapsedNs).put("start_candidate", triggered))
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
        session?.let {
            session = null
            it.close()
            record(JSONObject().put("event", "session_end"))
        }
        super.onPause()
    }
}
