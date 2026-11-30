package dev.koememo.phone.transcription.infrastructure

import android.content.Context
import dev.koememo.phone.sessions.domain.AudioSession
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.speakers.infrastructure.SpeakerStore
import dev.koememo.phone.transcription.domain.CaptionAudio
import dev.koememo.phone.transcription.domain.CaptionClock
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.phone.transcription.domain.MediaRange
import dev.koememo.phone.transcription.domain.SavedCaption
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.domain.intervalSpeaker
import dev.koememo.phone.transcription.domain.sentenceEnds
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.LocalTranscription
import dev.koememo.sync.RunTimeline
import org.json.JSONObject
import java.io.File

internal data class ManuscriptPage(val complete: Boolean, val lines: List<TranscriptLine>, val error: String? = null,
                        val processed: List<MediaRange> = emptyList(), val speech: List<MediaRange> = emptyList())

internal fun Context.manuscriptPage(clip: SessionClip, model: AsrChoice, speakerData: JSONObject,
    speakerNames: JSONObject, run: RunTimeline?): ManuscriptPage {
    val checkpoint = LocalTranscription(this, clip, model)
    val data = checkpoint.snapshot()
    val lines = transcriptLines(this, clip, model, speakerData, speakerNames, data)
    val processed = mutableListOf<MediaRange>()
    val speech = mutableListOf<MediaRange>()
    val span = clip.span
    if (span != null && !clip.hashMismatch && clip.run != null && clip.run === run) {
        val windows = data.getJSONArray("windows")
        for (i in 0 until windows.length()) {
            val row = windows.getJSONObject(i)
            val start = row.getLong("start_ms")
            val end = row.optLong("end_ms", start + 15000)
            val extent = MediaRange(span.startUs + start * 1000, minOf(span.endUs, span.startUs + end * 1000))
            if (extent.from < extent.until) {
                processed.add(extent)
                if (row.optString("text").isNotBlank()) speech.add(extent)
            }
        }
    }
    return ManuscriptPage(data.optBoolean("complete"), lines, processed = processed, speech = speech)
}

internal fun savedCaptions(target: File, session: AudioSession, lines: List<LiveLine>,
    speakerData: JSONObject, speakerNames: JSONObject): List<SavedCaption> {
    if (lines.isEmpty()) return emptyList()
    val notes = CaptionNotes(target).read()
    val clock = CaptionClock(session)
    val turns = session.clips.associateWith { SpeakerStore.turns(speakerData, it) }
    return lines.map { line ->
        val audio = clock.audio(line)
        val note = notes.optJSONObject(CaptionNotes.key(line))
        val speaker = audio.mapNotNull { slice ->
            turns[slice.clip]?.let { SpeakerStore.label(it, (slice.fromUs / 1000).toInt(),
                ((slice.untilUs + 999) / 1000).toInt(), speakerNames) }
        }.distinct().joinToString(" · ")
        val requireFull = sentenceEnds((note?.opt("edit") as? String) ?: (note?.opt(captionRepairKey(audio)) as? String) ?: line.text).size > 1
        val speakerId = audio.map { slice ->
            intervalSpeaker((slice.fromUs / 1000).toInt(), ((slice.untilUs + 999) / 1000).toInt(), turns[slice.clip].orEmpty(), requireFull)
        }.distinct().singleOrNull()
        val first = audio.firstOrNull()
        val wall = first?.clip?.run?.timeAt(first.clip.file.name, first.fromUs / 1000)
        SavedCaption(line, audio, note?.opt("edit") as? String,
            note?.opt(captionRepairKey(audio)) as? String, speaker, speakerId, wall, audio.flatMap { slice ->
                turns[slice.clip].orEmpty().filter { turn ->
                    turn.end * 1000L > slice.fromUs && turn.start * 1000L < slice.untilUs
                }.map { it.id }
            }.distinct())
    }
}

internal fun captionRepairKey(audio: List<CaptionAudio>) =
    "repair:" + audio.joinToString("|") { "${it.clip.hash}:${it.fromUs}:${it.untilUs}" }
