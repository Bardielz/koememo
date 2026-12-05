package dev.koememo.phone.transcription.infrastructure.offline

import dev.koememo.phone.transcription.domain.RecognitionResult
import dev.koememo.phone.transcription.domain.TimedText
import dev.koememo.phone.transcription.domain.overlaps
import dev.koememo.phone.transcription.domain.WordChange
import dev.koememo.phone.transcription.domain.TranscriptReview
import android.content.Context
import android.util.AtomicFile
import com.k2fsa.sherpa.onnx.*
import dev.koememo.phone.playback.infrastructure.RecordingDecoder
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.transcription.domain.DistantSpeechEnhancer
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
    private val legacyStore = AtomicFile(File(context.filesDir, "transcripts/$modelKey-15s-v1-${clip.hash}.json"))
    private val source = clip.file.canonicalFile.toPath().let { path ->
        val root = File(context.filesDir, "audio").canonicalFile.toPath()
        require(path.startsWith(root)) { "找不到原音来源" }
        root.relativize(path).toString()
    }
    private val store = AtomicFile(File(context.filesDir, "transcripts/stream-v1/$source.${clip.hash}.$modelKey.json"))
    private val edits = AtomicFile(File(context.filesDir, "transcript-edits/$source.${clip.hash}.$modelKey-15s-v1.json"))
    private val review = AtomicFile(File(context.filesDir, "transcript-review/$source.${clip.hash}.$modelKey.json"))
    fun reviews() = readJson(review, ::JSONObject)
    fun reviewed(start: Int, key: String) = reviews().optJSONObject(start.toString())?.optString("key") == key

    fun propose(start: Int, end: Int, source: String, key: String, pairs: List<WordChange>) = synchronized(transcriptFiles) {
        val rows = reviews()
        val id = start.toString()
        if (!corrections().has(id)) {
            val decided = TranscriptReview.changes(rows.optJSONObject(id), source).filter { it.accepted || it.dismissed }
            val fresh = pairs.filterNot { p -> decided.any { it.overlaps(p) } }
            rows.put(id, JSONObject().put("source", source).put("end", end).put("key", key).put("pairs", JSONArray((decided + fresh).sortedBy { it.offset }.map { it.json() })))
            writeJson(review, rows)
        }
    }

    fun decide(start: Int, source: String, pair: WordChange, accept: Boolean) = synchronized(transcriptFiles) {
        val rows = reviews()
        val id = start.toString()
        val row = rows.getJSONObject(id)
        val pairs = TranscriptReview.changes(row, source).toMutableList()
        val index = pairs.indexOf(pair)
        check(index >= 0 && !corrections().has(id)) { "文字稿已更新" }
        pairs[index] = pair.copy(accepted = accept, automatic = false, dismissed = !accept)
        row.put("pairs", JSONArray(pairs.map { it.json() }))
        writeJson(review, rows)
    }

    fun snapshot() = readJson(store) {
        readJson(legacyStore) { JSONObject().put("model", modelKey).put("sha256", clip.hash).put("windows", JSONArray()) }
    }
    fun corrections() = readJson(edits, ::JSONObject)
    fun correct(startMs: Int, replacement: String?, original: String? = null, end: Int? = null) = synchronized(transcriptFiles) {
        val data = corrections()
        if (replacement == null) {
            val rows = reviews()
            val row = rows.optJSONObject(startMs.toString())
            if (row != null) {
                val pairs = TranscriptReview.changes(row, row.getString("source"))
                row.put("pairs", JSONArray(pairs.map { it.copy(accepted = false, automatic = false, dismissed = true).json() }))
                writeJson(review, rows)
            }
            data.remove(startMs.toString())
        } else if (original != null && end != null) {
            data.put(startMs.toString(), JSONObject().put("source", original).put("end", end).put("text", replacement))
        } else data.put(startMs.toString(), replacement)
        writeJson(edits, data)
    }

    fun run(data: JSONObject, recognizer: PhoneRecognizer, cancelled: () -> Boolean,
            prefix: AcousticContext? = null, saved: () -> Unit): AcousticContext? {
        val rows = data.getJSONArray("windows")
        if (rows.length() > 0 && !data.has("stream_version")) {
            runLegacy(data, recognizer, cancelled, saved)
            return null
        }
        val enhanced = data.optBoolean(PhoneExperiments.DISTANT_SPEECH, PhoneExperiments.distantSpeech(app))
        data.put(PhoneExperiments.DISTANT_SPEECH, enhanced).put("stream_version", 1)
        val carry = transcribeFile(clip, data, enhanced, recognizer, cancelled, prefix) { update ->
            val result = RecognitionResult(update.text, update.words.map { TimedText(it.text, it.startMs, it.endMs) })
            rows.put(result.window(update.startSample / 16, update.endSample / 16)
                .put("start_frame", update.startSample).put("end_frame", update.endSample)
                .put("carry_frames", update.carrySamples))
            writeJson(store, data)
            saved()
        }
        data.put("complete", true)
        writeJson(store, data)
        return carry
    }

    private fun runLegacy(data: JSONObject, recognizer: PhoneRecognizer, cancelled: () -> Boolean, saved: () -> Unit) {
        val windows = data.getJSONArray("windows")
        var index = 0
        var startMs = 0L
        // Existing transcripts keep their original frontend, including legacy checkpoints.
        val enhanced = data.optBoolean(PhoneExperiments.DISTANT_SPEECH,
            windows.length() == 0 && PhoneExperiments.distantSpeech(app))
        data.put(PhoneExperiments.DISTANT_SPEECH, enhanced)
        var enhancer: DistantSpeechEnhancer? = null
        val checkpointMs = windows.optJSONObject(windows.length() - 1)?.optLong("end_ms") ?: 0L
        val seekFrame = if (!enhanced && checkpointMs == windows.length() * 15_000L) checkpointMs * 16 else 0L
        RecordingDecoder.read(clip.file, clip.hash, resumeFrame16k = seekFrame, onStartFrame = { start ->
            if (start > 0) {
                index = windows.length()
                startMs = checkpointMs
            }
        }) { samples, rate, count ->
            if (cancelled()) throw CancellationException()
            val endMs = startMs + count * 1000L / rate
            if (enhanced) {
                // Reconstruct the filter state on resume, including windows with saved text.
                val processor = enhancer?.takeIf { it.sampleRate == rate }
                    ?: DistantSpeechEnhancer(rate).also { enhancer = it }
                processor.process(samples)
            }
            if (index >= windows.length()) {
                val result = recognizer.recognizeWindow(samples, rate)
                windows.put(result.window(startMs, endMs))
                writeJson(legacyStore, data)
                saved()
            }
            startMs = endMs
            index++
        }
        check(windows.length() > 0) { "文件没有可解码的音频" }
        data.put("complete", true)
        writeJson(legacyStore, data)
    }
    companion object {
        fun recognizer(context: Context): OfflineRecognizer {
            val model = AsrModel.directory(context)
            return OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(File(model, "model.int8.onnx").path, "auto", true),
                tokens = File(model, "tokens.txt").path, numThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4), provider = "cpu")))
        }
    }
}
