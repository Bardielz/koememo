package dev.koememo.phone.settings.infrastructure

import android.content.Context

internal object PhoneExperiments {
    fun prefs(context: Context) = context.getSharedPreferences("experiments", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)
    const val DISTANT_SPEECH = "distant_speech_v1"
    fun distantSpeech(context: Context) = enabled(context) && prefs(context).getBoolean(DISTANT_SPEECH, false)
    fun inferenceMetrics(context: Context) = enabled(context) && prefs(context).getBoolean("inference_metrics", false)
    fun collectMetrics(context: Context) = prefs(context).let {
        it.getBoolean("enabled", false) && it.getBoolean("sync_metrics", false)
    }
}
