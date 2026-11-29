package dev.koememo.phone.transcription.infrastructure.offline

import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.transcription.domain.DistantSpeechEnhancer
import android.content.Context
import android.util.AtomicFile
import com.k2fsa.sherpa.onnx.*
import dev.koememo.phone.playback.infrastructure.RecordingDecoder
import dev.koememo.phone.sessions.domain.SessionClip
import java.io.File
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject

// Readers and writers share the lock because AtomicFile.openRead may recover an interrupted write.
private val transcriptFiles = Any()

internal fun readJson(file: AtomicFile, initial: () -> JSONObject): JSONObject = synchronized(transcriptFiles) {
    try { file.openRead().bufferedReader().use { JSONObject(it.readText()) } }
    catch (_: java.io.FileNotFoundException) { initial() }
}

internal fun writeJson(file: AtomicFile, json: JSONObject) = synchronized(transcriptFiles) {
    val directory = requireNotNull(file.baseFile.parentFile)
    check(directory.isDirectory || directory.mkdirs()) { "无法创建文字稿目录" }
    val out = file.startWrite()
    try { out.write(json.toString().toByteArray()); file.finishWrite(out) }
    catch (error: Exception) { file.failWrite(out); throw error }
}

internal class LocalTranscription(context: Context, val clip: SessionClip, choice: AsrChoice = AsrChoice.legacy) {
    private val app = context.applicationContext
    private val modelKey = choice.key
    private val store = AtomicFile(File(context.filesDir, "transcripts/$modelKey-15s-v1-${clip.hash}.json"))
    private val source = clip.file.canonicalFile.toPath().let { path ->
        val root = File(context.filesDir, "audio").canonicalFile.toPath()
        require(path.startsWith(root)) { "找不到原音来源" }
        root.relativize(path).toString()
    }
    private val edits = AtomicFile(File(context.filesDir, "transcript-edits/$source.${clip.hash}.$modelKey-15s-v1.json"))
    fun snapshot() = readJson(store) {
        JSONObject().put("model", modelKey).put("sha256", clip.hash).put("windows", JSONArray())
    }
    fun corrections() = readJson(edits, ::JSONObject)
    fun correct(startMs: Int, replacement: String?) = synchronized(transcriptFiles) {
        val data = corrections()
        if (replacement == null) data.remove(startMs.toString()) else data.put(startMs.toString(), replacement)
        writeJson(edits, data)
    }

    fun run(data: JSONObject, recognizer: PhoneRecognizer, cancelled: () -> Boolean, saved: () -> Unit) {
        val windows = data.getJSONArray("windows")
        var index = 0
        var startMs = 0L
        // Existing transcripts keep their original frontend, including legacy checkpoints.
        val enhanced = data.optBoolean(PhoneExperiments.DISTANT_SPEECH,
            windows.length() == 0 && PhoneExperiments.distantSpeech(app))
        data.put(PhoneExperiments.DISTANT_SPEECH, enhanced)
        var enhancer: DistantSpeechEnhancer? = null
        RecordingDecoder.read(clip.file, clip.hash) { samples, rate, count ->
            if (cancelled()) throw CancellationException()
            val endMs = startMs + count * 1000L / rate
            if (enhanced) {
                // Reconstruct the filter state on resume, including windows with saved text.
                val processor = enhancer?.takeIf { it.sampleRate == rate }
                    ?: DistantSpeechEnhancer(rate).also { enhancer = it }
                processor.process(samples)
            }
            if (index >= windows.length()) {
                val text = recognizer.transcribe(samples, rate)
                windows.put(JSONObject().put("start_ms", startMs).put("end_ms", endMs).put("text", text))
                writeJson(store, data)
                saved()
            }
            startMs = endMs
            index++
        }
        check(windows.length() > 0) { "文件没有可解码的音频" }
        data.put("complete", true)
        writeJson(store, data)
    }
    companion object {
        fun recognizer(context: Context): OfflineRecognizer {
            val model = AsrModel.directory(context)
            return OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(File(model, "model.int8.onnx").path, "auto", true),
                tokens = File(model, "tokens.txt").path, numThreads = 2, provider = "cpu")))
        }
    }
}
