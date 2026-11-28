package dev.koememo.phone.transcription.infrastructure

import android.content.Context
import dev.koememo.asr.streaming.AsrUpdate
import dev.koememo.asr.streaming.GgufStreamingAsr
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.transcription.application.OnlineCaptionStream
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.AsrFamily
import dev.koememo.phone.transcription.infrastructure.offline.ggufFamily
import dev.koememo.phone.transcription.infrastructure.offline.runtime
import java.io.File

internal object LiveAsrEngine {
    private const val KEY = "streaming_gguf"
    fun selected(context: Context): AsrChoice? {
        if (!PhoneExperiments.enabled(context)) return null
        val key = PhoneExperiments.prefs(context).getString(KEY, null)
        return AsrChoice.choices.find { it.family != AsrFamily.SENSE && it.key == key }
    }
    fun select(context: Context, choice: AsrChoice?) {
        PhoneExperiments.prefs(context).edit().putString(KEY, choice?.key).apply()
    }
    fun installed(context: Context, choice: AsrChoice? = selected(context)): Boolean {
        if (choice == null) return LiveModel.installed(context)
        val family = choice.family
        val dir = family.directory(context)
        return File(dir, family.encoder).isFile && File(dir, family.decoder).isFile
    }
    fun open(context: Context, emit: (AsrUpdate) -> Unit) = selected(context).let { choice ->
        if (choice == null) OnlineCaptionStream(LiveModel.open(context), emit)
        else {
            val family = choice.family
            val dir = family.directory(context)
            GgufStreamingAsr.open(context, family.ggufFamily(), File(dir, family.encoder), File(dir, family.decoder),
                choice.runtime(context), emit)
        }
    }
}
