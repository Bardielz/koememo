package dev.koememo.phone.settings.presentation

import android.app.Activity
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import dev.koememo.phone.recording.infrastructure.PhoneCaptureService
import dev.koememo.phone.recording.infrastructure.RecordingLiveNotification
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.telemetry.showSyncHistory

internal fun showExperiments(activity: Activity, chooseLiveEncoder: (() -> Unit)? = null,
                             chooseLiveModel: (() -> Unit)? = null) {
    val settings = PhoneExperiments.prefs(activity)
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
    val distantSpeech = MaterialSwitch(activity).apply {
        minimumHeight = dp(48)
        setText(R.string.asr_distant_speech)
        isChecked = settings.getBoolean(PhoneExperiments.DISTANT_SPEECH, false)
        isEnabled = master.isChecked
        setOnCheckedChangeListener { _, checked ->
            settings.edit().putBoolean(PhoneExperiments.DISTANT_SPEECH, checked).apply()
        }
    }
    val encoder = chooseLiveEncoder?.let { choose ->
        MaterialButton(activity).apply {
            setText(R.string.live_encoder)
            isEnabled = master.isChecked
            setOnClickListener { choose() }
        }
    }
    val model = chooseLiveModel?.let { choose ->
        MaterialButton(activity).apply {
            setText(R.string.live_model_choice)
            isEnabled = master.isChecked
            setOnClickListener { choose() }
        }
    }
    master.setOnCheckedChangeListener { _, checked ->
        settings.edit().putBoolean("enabled", checked).apply()
        metrics.isEnabled = checked
        inference.isEnabled = checked
        distantSpeech.isEnabled = checked
        encoder?.isEnabled = checked
        model?.isEnabled = checked
    }
    val capture = activity.getSharedPreferences(PhoneCaptureService.STATE, Activity.MODE_PRIVATE)
    column.addView(MaterialSwitch(activity).apply {
        minimumHeight = dp(48)
        setText(R.string.notice_lock_captions)
        isChecked = capture.getBoolean(RecordingLiveNotification.LOCK_CAPTIONS, false)
        setOnCheckedChangeListener { _, checked ->
            capture.edit().putBoolean(RecordingLiveNotification.LOCK_CAPTIONS, checked).apply()
        }
    })
    column.addView(master)
    column.addView(distantSpeech)
    column.addView(metrics)
    column.addView(android.widget.TextView(activity).apply {
        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
        setText(R.string.sync_metrics_explanation)
    })
    column.addView(inference)
    if (model != null) column.addView(model)
    if (encoder != null) column.addView(encoder)
    column.addView(MaterialButton(activity).apply {
        setText(R.string.sync_history)
        setOnClickListener { showSyncHistory(activity) }
    })
    MaterialAlertDialogBuilder(activity).setTitle(R.string.experimental)
        .setView(ScrollView(activity).apply { addView(column) }).setPositiveButton(android.R.string.ok, null).show()
}
