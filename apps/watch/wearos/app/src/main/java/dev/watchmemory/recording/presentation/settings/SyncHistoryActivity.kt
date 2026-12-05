package dev.watchmemory.recording.presentation.settings

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import dev.koememo.telemetry.readHistory
import dev.watchmemory.recording.presentation.RotaryScrollView
import dev.watchmemory.recording.presentation.WatchUi
import java.io.File

class SyncHistoryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = { v: Int -> WatchUi.dp(this, v) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(26), dp(24), dp(36))
        }
        content.addView(TextView(this).apply {
            text = "最近同步统计"
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(WatchUi.TextPrimary)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val message = TextView(this).apply {
            text = "正在读取…"
            textSize = 11.5f
            setTextColor(WatchUi.TextSecondary)
            setLineSpacing(0f, 1.3f)
        }
        val card = WatchUi.card(this).apply {
            addView(message, LinearLayout.LayoutParams(-1, -2))
        }
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        content.addView(WatchUi.button(this, "返回", WatchUi.ButtonTone.SECONDARY) { finish() },
            LinearLayout.LayoutParams(-1, -2))

        setContentView(RotaryScrollView(this).apply { isFillViewport = true; addView(content) })
        Thread {
            val report = runCatching { readHistory(File(filesDir, "diagnostics")) }
                .getOrElse { "读取失败：${it.localizedMessage}" }
            runOnUiThread { if (!isFinishing && !isDestroyed) message.text = report }
        }.start()
    }
}
