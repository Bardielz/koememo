package dev.koememo.phone.transcription.infrastructure.lab

import dev.koememo.phone.sessions.infrastructure.requireRun
import android.content.Context
import dev.koememo.phone.playback.domain.AudioTrack
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.phone.sessions.domain.isPhoneSession
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.speakers.infrastructure.SessionSpeakers
import dev.koememo.phone.speakers.infrastructure.SpeakerStore
import dev.koememo.phone.transcription.domain.ManuscriptRow
import dev.koememo.phone.transcription.domain.TranscriptLine
import dev.koememo.phone.transcription.domain.manuscriptRows
import dev.koememo.phone.transcription.infrastructure.CaptionJournal
import dev.koememo.phone.transcription.infrastructure.manuscriptPage
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.savedCaptions
import java.io.File
import java.util.IdentityHashMap

internal data class SearchSource(val line: TranscriptLine, val key: String, val clips: List<SessionClip>) {
    fun sameSource(other: SearchSource) = key == other.key && line.start == other.line.start &&
        line.end == other.line.end && line.text == other.line.text && line.clip.hash == other.line.clip.hash

    fun tracks() = clips.map { clip -> AudioTrack(clip.file,
        clip.span?.let { (it.endUs - it.startUs) / 1000 }, clip.span) }
}

internal class SemanticManuscript(val sources: List<SearchSource>) {
    val lines = sources.map { it.line }
    private val byLine = IdentityHashMap<TranscriptLine, SearchSource>().apply {
        for (source in sources) put(source.line, source)
    }
    fun source(line: TranscriptLine): SearchSource = byLine.getValue(line)
    fun key(line: TranscriptLine): String = source(line).key
}

internal fun Context.searchManuscript(directory: File, engine: AsrChoice, watchRun: String? = null): SemanticManuscript {
    val session = loadAudioSession(directory, run = directory.requireRun(watchRun))
    val run = session.runs.singleOrNull()
    val store = SpeakerStore(this, directory, SessionSpeakers(this, directory, watchRun).method(), watchRun)
    val data = store.analysis()
    val names = store.names()
    val pages = session.clips.filterNot { it.hashMismatch }.map { manuscriptPage(it, engine, data, names, run) }
    val journal = if (directory.isPhoneSession() && File(directory, CaptionJournal.FILE).isFile)
        CaptionJournal(directory).read() else emptyList()
    val captions = savedCaptions(directory, session, journal, data, names)
    val rows = manuscriptRows(run, pages.flatMap { it.lines }, captions, pages.flatMap { it.processed }, pages.flatMap { it.speech })
    val seen = mutableSetOf<Pair<String, Int>>()
    val sources = buildList {
        for (row in rows) when (row) {
            is ManuscriptRow.Paragraph -> for (part in row.parts) {
                val line = part.line
                if (line.text.isNotBlank() && seen.add(line.clip.file.name to line.start))
                    add(SearchSource(line, line.clip.file.name, listOf(line.clip)))
            }
            is ManuscriptRow.Caption -> {
                val caption = row.value
                val text = caption.edited ?: caption.repair ?: caption.line.text.takeIf { caption.line.kind == "sentence" }
                val first = caption.audio.firstOrNull() ?: continue
                if (text.isNullOrBlank()) continue
                // One sentence can span two physical files. Keep all verified slices in the identity.
                val key = "caption/${caption.line.kind}/${caption.line.start}/${caption.line.end}/" +
                    stableDigest(caption.audio.joinToString("|") { "${it.clip.file.name}:${it.clip.hash}:${it.fromUs}:${it.untilUs}" })
                val line = TranscriptLine(first.clip, (first.fromUs / 1000).toInt(), ((first.untilUs + 999) / 1000).toInt(),
                    text, null, listOfNotNull(caption.speakerId), caption.speaker, caption.wall, null, null)
                add(SearchSource(line, key, caption.audio.map { it.clip }))
            }
        }
    }
    return SemanticManuscript(sources)
}
