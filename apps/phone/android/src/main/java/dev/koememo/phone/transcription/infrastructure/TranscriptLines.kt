package dev.koememo.phone.transcription.infrastructure

import android.content.Context
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.speakers.infrastructure.SpeakerStore
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.LocalTranscription
import org.json.JSONObject

internal fun transcriptLines(context: Context, clip: SessionClip, choice: AsrChoice, analysis: JSONObject,
                            names: JSONObject, snapshot: JSONObject): List<TranscriptLine> {
    val edits = LocalTranscription(context, clip, choice).corrections()
    val turns = SpeakerStore.turns(analysis, clip)
    val windows = snapshot.getJSONArray("windows")
    return buildList {
        for (i in 0 until windows.length()) {
            val row = windows.getJSONObject(i)
            val start = row.getInt("start_ms")
            val end = row.optInt("end_ms", start + 15000)
            val original = row.getString("text")
            val edit = edits.optString(start.toString()).takeIf { edits.has(start.toString()) }
            if ((edit ?: original).isBlank() && edit == null) continue
            val overlaps = turns.orEmpty().filter { it.end > start && it.start < end }
            val ids = overlaps.map { it.id }.distinct().sorted()
            val speaker = turns?.let { SpeakerStore.label(it, start, end, names) } ?: "未区分发言人"
            val span = clip.span?.takeUnless { clip.hashMismatch }
            fun wall(ms: Int) = span?.let { clip.run?.timeAt(it.file, ms.toLong()) }
            add(TranscriptLine(clip, start, end, original, edit, ids, speaker, wall(start), wall(end),
                span?.contextAt(start),
                overlaps.minOfOrNull { maxOf(it.start,start) }, overlaps.maxOfOrNull { minOf(it.end,end) }))
        }
    }
}
