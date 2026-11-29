package dev.koememo.phone.transcription.domain

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Offsets are relative to the decoded PCM window, not to wall time. */
internal data class TimedText(val text: String, val start: Int, val end: Int)
internal data class RecognitionResult(val text: String, val words: List<TimedText> = emptyList()) {
    fun window(start: Long, end: Long) = JSONObject().put("text", text).put("start_ms", start).put("end_ms", end).apply {
        if (words.isNotEmpty()) put("words", JSONArray(words.map {
            JSONArray().put(it.text).put(it.start).put(it.end)
        }))
    }
    companion object {
        fun aligned(text: String, tokens: Array<String>, times: FloatArray, durations: FloatArray, length: Int): RecognitionResult {
            val plain = RecognitionResult(text)
            if (tokens.isEmpty() || tokens.size != times.size || durations.size != times.size) return plain
            val words = ArrayList<TimedText>()
            var cursor = 0
            for (i in tokens.indices) {
                val token = tokens[i].removePrefix("▁")
                if (token.isBlank() || !times[i].isFinite() || !durations[i].isFinite()) return plain
                val at = text.indexOf(token, cursor)
                if (at < 0 || text.substring(cursor, at).any { it.isLetterOrDigit() }) return plain
                val start = (times[i] * 1000).roundToInt()
                val end = ((times[i] + durations[i]) * 1000).roundToInt()
                if (start < (words.lastOrNull()?.end ?: 0) || end !in (start + 1)..length) return plain
                words += TimedText(text.substring(cursor, at + token.length), start, end)
                cursor = at + token.length
            }
            if (text.substring(cursor).any { it.isLetterOrDigit() }) return plain
            val last = words.last()
            words[words.lastIndex] = last.copy(text = last.text + text.substring(cursor))
            return RecognitionResult(text, words)
        }
    }
}
