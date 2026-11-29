package dev.koememo.phone.transcription.infrastructure

import dev.koememo.phone.speakers.domain.SpeakerTurn
import dev.koememo.phone.transcription.domain.AlignedWord
import dev.koememo.phone.transcription.domain.intervalSpeaker
import dev.koememo.phone.transcription.domain.sentenceEnds
import dev.koememo.phone.transcription.domain.wordSpeaker
import dev.koememo.phone.transcription.domain.TimedText
import dev.koememo.phone.transcription.domain.TranscriptReview
import android.content.Context
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.speakers.infrastructure.SpeakerStore
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.LocalTranscription
import org.json.JSONObject

internal fun transcriptLines(context: Context, clip: SessionClip, choice: AsrChoice, analysis: JSONObject,
                            names: JSONObject, snapshot: JSONObject): List<TranscriptLine> {
    val local = LocalTranscription(context, clip, choice)
    val edits = local.corrections()
    val reviews = local.reviews()
    val turns = SpeakerStore.turns(analysis, clip)
    val windows = snapshot.getJSONArray("windows")
    return buildList {
        for (i in 0 until windows.length()) {
            val row = windows.getJSONObject(i)
            val start = row.getInt("start_ms")
            val end = row.optInt("end_ms", start + 15000)
            val windowTurns = turns.orEmpty().filter { it.end > start && it.start < end }
            val words = row.optJSONArray("words")
            var wordIndex = 0
            for (part in timedParts(row, start, end, windowTurns, edits, reviews)) {
                val original = part.text
                val start = part.start
                val end = part.end
                val entry = edits.opt(start.toString())
                val edit = when (entry) {
                    is String -> entry
                    is JSONObject -> entry.optString("text").takeIf { entry.optString("source") == original && entry.optInt("end") == end }
                    else -> null
                }
                val aligned = mutableListOf<AlignedWord>()
                var offset = 0
                if (words != null) while (wordIndex < words.length()) {
                    val token = words.getJSONArray(wordIndex)
                    val from = row.getInt("start_ms") + token.getInt(1)
                    val until = row.getInt("start_ms") + token.getInt(2)
                    if (from >= end) break
                    wordIndex++
                    val tokenText = token.getString(0)
                    if (from < start || until > end || until <= from || !original.startsWith(tokenText, offset)) continue
                    aligned.add(AlignedWord(offset, offset + tokenText.length, from, until, wordSpeaker(from, until, windowTurns)))
                    offset += tokenText.length
                }
                if ((edit ?: original).isBlank() && edit == null) continue
                val overlaps = windowTurns.filter { it.end > start && it.start < end }
                val ids = overlaps.map { it.id }.distinct().sorted()
                val speaker = turns?.let { SpeakerStore.label(it, start, end, names) } ?: "未区分发言人"
                val span = clip.span?.takeUnless { clip.hashMismatch }
                fun wall(ms: Int) = span?.let { clip.run?.timeAt(it.file, ms.toLong()) }
                add(TranscriptLine(clip, start, end, original, edit, ids, speaker, wall(start), wall(end),
                    span?.contextAt(start),
                    overlaps.minOfOrNull { maxOf(it.start,start) }, overlaps.maxOfOrNull { minOf(it.end,end) },
                    TranscriptReview.changes(reviews.optJSONObject(start.toString()), original),
                    if (offset == original.length) aligned else emptyList(), intervalSpeaker(start, end, overlaps,
                        requireFull = sentenceEnds(edit ?: original).size > 1), row.getInt("start_ms")))
            }
        }
    }
}

// Keep user-edited spans stable if the speaker analysis is later replaced or extended.
internal fun timedParts(row: JSONObject, start: Int, end: Int, turns: List<SpeakerTurn>, edits: JSONObject,
                       reviews: JSONObject = JSONObject()): List<TimedText> {
    val plain = listOf(TimedText(row.getString("text"), start, end))
    val words = row.optJSONArray("words") ?: return plain
    if (words.length() == 0 || edits.opt(start.toString()) is String) return plain
    val parts = mutableListOf<TimedText>()
    var previousIds: Set<Int>? = null
    var lockedUntil = -1
    for (i in 0 until words.length()) {
        val word = words.getJSONArray(i)
        val from = start + word.getInt(1)
        val until = start + word.getInt(2)
        val ids = turns.filter { it.start < until && it.end > from }.mapTo(mutableSetOf()) { it.id }
        val key = from.toString()
        val saved = edits.optJSONObject(key) ?: reviews.optJSONObject(key)?.takeIf { row ->
            val pairs = row.optJSONArray("pairs")
            pairs != null && (0 until pairs.length()).any { pairs.getJSONObject(it).optBoolean("accepted") }
        }
        val append = from < lockedUntil || (saved == null && previousIds == ids && lockedUntil < 0)
        if (append && parts.isNotEmpty()) {
            val previous = parts.last()
            parts[parts.lastIndex] = previous.copy(text = previous.text + word.getString(0), end = until)
        } else {
            parts.add(TimedText(word.getString(0), from, until))
            lockedUntil = saved?.optInt("end", -1) ?: -1
        }
        previousIds = ids
    }
    return parts
}
