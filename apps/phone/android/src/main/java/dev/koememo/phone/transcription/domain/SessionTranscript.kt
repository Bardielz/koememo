package dev.koememo.phone.transcription.domain

import dev.koememo.phone.sessions.domain.AudioSession
import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.sync.MarkPosition
import dev.koememo.sync.RunTimeline

/** Half-open interval on one run's retained-media clock. */
internal data class MediaRange(val from: Long, val until: Long)
internal data class CaptionAudio(val clip: SessionClip, val fromUs: Long, val untilUs: Long)
internal data class SavedCaption(val line: LiveLine, val audio: List<CaptionAudio>, val edited: String?,
                                 val repair: String?, val speaker: String, val speakerId: Int? = null, val wall: Long? = null,
                                 val speakerIds: List<Int> = listOfNotNull(speakerId)) {
    val range: MediaRange? get() {
        val first = audio.firstOrNull() ?: return null
        val last = audio.last()
        return MediaRange(first.clip.span!!.startUs + first.fromUs, last.clip.span!!.startUs + last.untilUs)
    }
}
internal sealed interface ManuscriptRow {
    data class Caption(val value: SavedCaption) : ManuscriptRow
    data class Paragraph(val parts: List<ReadingPart>) : ManuscriptRow
}

/** Identify speakers in the displayed excerpt; keep multi-voice paragraphs intact when filtering. */
internal fun ManuscriptRow.speakerIds(): List<Int> = when (this) {
    is ManuscriptRow.Caption -> value.speakerIds
    is ManuscriptRow.Paragraph -> parts.flatMap { part ->
        val words = part.line.displayWords
        if (words.none { it.speaker != null }) part.line.speakers
        else words.filter { it.until > part.sourceOffset && it.from < part.sourceOffset + part.text.length }
            .mapNotNull { it.speaker }
    }
}.filter { it > 0 }.distinct()

/** Only align a journal with a unique run and an unbroken sequence of verified local files. */
internal class CaptionClock(session: AudioSession) {
    val run = session.runs.singleOrNull()
    private val clips = session.clips.associateBy { it.file.name }
    private val indices = run?.spans.orEmpty().mapIndexed { i, span -> span.file to i }.toMap()

    fun audio(line: LiveLine): List<CaptionAudio> {
        val clock = run ?: return emptyList()
        if (line.start < 0 || line.end < line.start || line.end > Long.MAX_VALUE / clock.rate) return emptyList()
        fun position(sample: Long) = clock.locateFrame(sample * clock.rate / 16000) as? MarkPosition.Audio
        val first = position(line.start) ?: return emptyList()
        val last = position(maxOf(line.start, line.end - 1)) ?: return emptyList()
        val a = indices.getValue(first.file)
        val b = indices.getValue(last.file)
        val slices = mutableListOf<CaptionAudio>()
        for (i in a..b) {
            val span = clock.spans[i]
            val clip = clips[span.file] ?: return emptyList()
            if (clip.run !== clock || clip.hashMismatch || clip.hash != span.hash ||
                (i > a && span.startUs != clock.spans[i - 1].endUs)) return emptyList()
            val from = if (i == a) first.offsetMs * 1000L else 0L
            val end = span.endUs - span.startUs
            val until = if (i == b) minOf(end, (last.offsetMs + 1L) * 1000) else end
            if (from >= until) return emptyList()
            slices.add(CaptionAudio(clip, from, until))
        }
        return slices
    }
}

private class Coverage(intervals: List<MediaRange>) {
    private val ranges = mutableListOf<MediaRange>()
    init {
        for (item in intervals.sortedBy { it.from }) {
            val last = ranges.lastOrNull()
            if (last == null || item.from > last.until) ranges.add(item)
            else if (item.until > last.until) ranges[ranges.lastIndex] = MediaRange(last.from, item.until)
        }
    }
    fun contains(item: MediaRange): Boolean {
        val pos = ranges.binarySearchBy(item.from) { it.from }
        val range = ranges.getOrNull(if (pos >= 0) pos else -pos - 2)
        return range != null && range.until >= item.until
    }
}

internal fun manuscriptRows(run: RunTimeline?, lines: List<TranscriptLine>, captions: List<SavedCaption>,
                            processed: List<MediaRange>, spoken: List<MediaRange>): List<ManuscriptRow> {
    if (captions.isEmpty()) return transcriptParagraphs(lines).map(ManuscriptRow::Paragraph)
    fun range(line: TranscriptLine): MediaRange? {
        val span = line.clip.span ?: return null
        if (line.clip.hashMismatch || run == null || line.clip.run !== run) return null
        return MediaRange(span.startUs + line.start * 1000L, minOf(span.endUs, span.startUs + line.end * 1000L))
    }
    val speech = Coverage(spoken + lines.mapNotNull(::range))
    val processedAudio = Coverage(processed)
    val retained = captions.filter { caption ->
        val extent = caption.range
        val coverage = if (caption.line.kind == "sentence" || caption.repair != null) speech else processedAudio
        caption.edited != null || extent == null || !coverage.contains(extent)
    }
    // Project a hand edit onto a longer recognition window only when both the audio
    // boundary and the wording agree. Keep the stored ASR and caption records intact.
    val projected = mutableSetOf<SavedCaption>()
    val edits = retained.filter { it.edited != null && it.line.kind == "sentence" && it.range != null }
    val resolved = if (edits.isEmpty()) lines else {
        val starts = edits.groupBy { it.range!!.from }
        val ends = edits.groupBy { it.range!!.until }
        lines.map { line ->
            val span = range(line)
            if (span == null || line.edit != null || line.changes.any { it.accepted && !it.automatic }) return@map line
            val left = starts[span.from]?.singleOrNull()?.takeIf { it.range!!.until < span.until }
            val right = ends[span.until]?.singleOrNull()?.takeIf { it.range!!.from > span.from }
            if (left == null && right == null) return@map line
            if (left != null && right != null && left.range!!.until > right.range!!.from) return@map line
            val text = line.text
            fun anchor(caption: SavedCaption?, prefix: Boolean): String? {
                if (caption == null || caption in projected) return null
                return listOfNotNull(caption.edited, caption.line.text).distinct().sortedByDescending { it.length }
                    .firstOrNull { word ->
                        word.isNotBlank() && word.length < text.length &&
                            (if (prefix) text.startsWith(word) else text.endsWith(word)) &&
                            text.indexOf(word) == text.lastIndexOf(word)
                    }
            }
            val prefix = anchor(left, true)
            val suffix = anchor(right, false)
            if (prefix == null && suffix == null) return@map line
            val from = prefix?.length ?: 0
            val until = text.length - (suffix?.length ?: 0)
            if (from > until) return@map line
            val merged = buildString {
                if (prefix != null) { projected.add(requireNotNull(left)); append(left.edited) }
                append(text, from, until)
                if (suffix != null) { projected.add(requireNotNull(right)); append(right.edited) }
            }
            line.copy(edit = merged)
        }
    }
    // Keep a partly refined utterance readable until its replacement covers the whole sentence.
    val retainedSpeech = Coverage(retained.filter { it.line.kind == "sentence" || it.edited != null || it.repair != null }
        .mapNotNull { it.range })
    val pending = retained.filterNot { it in projected }.sortedBy { it.range?.from ?: Long.MAX_VALUE }
    val result = mutableListOf<ManuscriptRow>()
    val group = mutableListOf<TranscriptLine>()
    fun flush() {
        result.addAll(transcriptParagraphs(group).map(ManuscriptRow::Paragraph))
        group.clear()
    }
    var i = 0
    for (line in resolved) {
        val extent = range(line)
        if (extent != null && line.edit == null && line.changes.none { it.accepted && !it.automatic } &&
            retainedSpeech.contains(extent)) continue
        while (i < pending.size && extent != null && (pending[i].range?.from ?: Long.MAX_VALUE) <= extent.from) {
            flush()
            result.add(ManuscriptRow.Caption(pending[i++]))
        }
        group.add(line)
    }
    flush()
    while (i < pending.size) result.add(ManuscriptRow.Caption(pending[i++]))
    return result
}
