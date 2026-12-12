package dev.koememo.phone.transcription.infrastructure

import dev.koememo.phone.transcription.infrastructure.offline.verifyForLoad
import android.content.Context
import com.k2fsa.sherpa.onnx.*
import dev.koememo.phone.bootstrap.PhoneInference
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.transcription.application.StreamingDecoder
import dev.koememo.phone.transcription.infrastructure.offline.modelReady
import java.io.File

internal object LiveModel {
    const val ID = "zipformer2-x-asr-160ms-zh-en-int8-20260605"
    const val ENABLED = "streaming_asr_enabled"
    const val SINGLE_ID = "$ID-single-v1"
    const val SINGLE_FILE = "encoder.single.int8.onnx"
    const val SINGLE_SHA = "0bb7949fa9991b39ea79824c394ee7a3e44d1a3fe152e26f5b824017abd821b8"
    private const val PREFS = "streaming-model"
    fun singleEnabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("single", false)
    fun useSingle(context: Context, enabled: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("single", enabled).apply()
    fun singleFile(context: Context) = File(File(context.filesDir, SINGLE_ID), SINGLE_FILE)
    const val DOWNLOAD = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-x-asr-160ms-streaming-zipformer-transducer-zh-en-punct-int8-2026-06-05.tar.bz2"
    val weights = mapOf(
        "encoder.int8.onnx" to "68633dced8b8891be5b9309496cd939bbeba9188f1c1774957196f11a491aa25",
        "decoder.onnx" to "a1cbc9eac2d5e3fb6617a218c67ad6daaa7f4e0fd225f08b2c22ab0413c8c257",
        "joiner.int8.onnx" to "aedb7fa697b2ab43f20499826fff7c997eea7d67db77be97769aeeeb726e63b3",
        "tokens.txt" to "b818a60878b9aae978cbb8ad594acbd403d76d1af2e31ef4197c84e2dbdba27c"
    )
    fun installed(context: Context) = modelReady(File(context.filesDir, ID), weights.keys)
    fun open(context: Context): StreamingDecoder {
        val dir = File(context.filesDir, ID)
        verifyForLoad(dir, weights)
        fun path(name: String) = File(dir, name).absolutePath
        fun load(encoder: String) = OnlineRecognizer(config = OnlineRecognizerConfig(modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(encoder, path("decoder.onnx"), path("joiner.int8.onnx")),
            tokens = path("tokens.txt"), modelType = "zipformer2", numThreads = 2)))
        val single = singleFile(context)
        val original = path("encoder.int8.onnx")
        val preferred = if (PhoneExperiments.enabled(context) && singleEnabled(context) && single.isFile &&
            PhoneInference.backends(context).offers(InferenceCapability.LIVE_SINGLE_CPU)) single.path else original
        val (model, initial) = withPortableFallback(preferred, original, { true }, {
            android.util.Log.w("KoeMemoLiveASR", "Single-stream model unavailable, loading original", it)
        }) { encoder ->
            try {
                if (encoder != original) verifyForLoad(requireNotNull(single.parentFile), mapOf(SINGLE_FILE to SINGLE_SHA))
                val recognizer = load(encoder)
                try { recognizer to recognizer.createStream() } catch (e: Throwable) {
                    recognizer.release()
                    throw e
                }
            } catch (error: RuntimeException) { throw InferenceUnavailable("Could not create live decoder", error) }
        }
        return object : StreamingDecoder {
            private var stream = initial
            override fun accept(pcm: FloatArray) { stream.acceptWaveform(pcm, 16000) }
            override fun drain(): Boolean {
                var advanced = false
                while (model.isReady(stream)) {
                    model.decode(stream)
                    advanced = true
                }
                return advanced
            }
            override fun finishInput() = stream.inputFinished()
            override fun text() = model.getResult(stream).text.trim()
            override fun endpoint() = model.isEndpoint(stream)
            override fun nextSentence() = model.reset(stream)
            override fun restart() {
                val next = model.createStream()
                stream.release()
                stream = next
            }
            override fun close() { try { stream.release() } finally { model.release() } }
        }
    }
}
