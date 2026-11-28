package dev.koememo.phone.settings

import android.app.Activity
import android.content.Context
import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.telemetry.showSyncHistory

internal object PhoneExperiments {
    private fun prefs(context: Context) = context.getSharedPreferences("experiments", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)
    fun inferenceMetrics(context: Context) = enabled(context) && prefs(context).getBoolean("inference_metrics", false)
    fun collectMetrics(context: Context) = prefs(context).let {
        it.getBoolean("enabled", false) && it.getBoolean("sync_metrics", false)
    }

    fun show(activity: Activity, chooseLiveEncoder: (() -> Unit)? = null) {
        val settings = prefs(activity)
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        val master = MaterialSwitch(activity).apply {
            minimumHeight = dp(48)
            setText(R.string.enable_experiments)
            isChecked = settings.getBoolean("enabled", false)
        }
        val metrics = MaterialSwitch(activity).apply {
            minimumHeight = dp(48)
            setText(R.string.sync_metrics)
            isChecked = settings.getBoolean("sync_metrics", false)
            isEnabled = master.isChecked
            setOnCheckedChangeListener { _, checked -> settings.edit().putBoolean("sync_metrics", checked).apply() }
        }
        val inference = MaterialSwitch(activity).apply {
            minimumHeight = dp(48)
            setText(R.string.inference_metrics)
            isChecked = settings.getBoolean("inference_metrics", false)
            isEnabled = master.isChecked
            setOnCheckedChangeListener { _, checked -> settings.edit().putBoolean("inference_metrics", checked).apply() }
        }
        val encoder = chooseLiveEncoder?.let { choose ->
            MaterialButton(activity).apply {
                setText(R.string.live_encoder)
                isEnabled = master.isChecked
                setOnClickListener { choose() }
            }
        }
        master.setOnCheckedChangeListener { _, checked ->
            settings.edit().putBoolean("enabled", checked).apply()
            metrics.isEnabled = checked
            inference.isEnabled = checked
            encoder?.isEnabled = checked
        }
        column.addView(master)
        column.addView(metrics)
        column.addView(inference)
        if (encoder != null) column.addView(encoder)
        column.addView(MaterialButton(activity).apply {
            setText(R.string.sync_history)
            setOnClickListener { showSyncHistory(activity) }
        })
        MaterialAlertDialogBuilder(activity).setTitle(R.string.experimental)
            .setView(column).setPositiveButton(android.R.string.ok, null).show()
    }
}
