package dev.koememo.phone.transcription.infrastructure

import android.content.Context
import dev.koememo.phone.transcription.domain.DistantSpeechEnhancer
import dev.koememo.asr.streaming.PcmTranscriptStream
import dev.koememo.asr.streaming.AsrUpdate
import dev.koememo.asr.streaming.RevisingStream
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.transcription.application.OnlineCaptionStream
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.AsrFamily
import dev.koememo.phone.transcription.infrastructure.offline.openWorker
import io.github.bardielz.fieldsignalkit.runtime.Workload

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
        return choice.family.installed(context)
    }
    fun open(context: Context, emit: (AsrUpdate) -> Unit, choice: AsrChoice? = selected(context)): PcmTranscriptStream {
        LargeModels.pool.clear()
        val stream = if (choice == null) OnlineCaptionStream(LiveModel.open(context), emit)
        else {
            val worker = choice.openWorker(context, Workload.LIVE, InferenceMetrics.enabled(context, choice.key))
            RevisingStream({ pcm, preview -> worker.transcribe(pcm, 16000, preview) }, emit, worker::close)
        }
        if (!PhoneExperiments.distantSpeech(context)) return stream
        // The caller supplies mono 16 kHz PCM here after converting the capture format.
        return object : PcmTranscriptStream by stream {
            private var enhancer = DistantSpeechEnhancer(16000)
            override fun accept(pcm: FloatArray) {
                enhancer.process(pcm)
                stream.accept(pcm)
            }
            override fun reset() {
                enhancer = DistantSpeechEnhancer(16000)
                stream.reset()
            }
        }
    }
}
