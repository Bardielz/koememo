package dev.koememo.phone.transcription.domain

import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.sync.ContextWindow

internal data class TranscriptLine(val clip: SessionClip, val start: Int, val end: Int, val original: String,
                                   val edit: String?, val speakers: List<Int>, val speaker: String,
                                   val wall: Long?, val until: Long?, val sensorWindow: ContextWindow?,
                                   val speechStart: Int? = null, val speechEnd: Int? = null,
                                   val changes: List<WordChange> = emptyList(), val alignedWords: List<AlignedWord> = emptyList(),
                                   val intervalSpeakerId: Int? = null, val windowStartMs: Int? = null) {
    val text get() = edit ?: TranscriptReview.render(original, changes)
    val displayWords get() = if (edit == null && changes.none { it.accepted }) alignedWords else emptyList()
    val confirmedText get() = edit ?: TranscriptReview.render(original, changes.filterNot { it.automatic })
}

/** Visible text may occupy part of a source window. Playback and edits retain the source identity. */
internal data class ReadingPart(val line: TranscriptLine, val text: String, val sourceOffset: Int = 0)

private val titlesAndInitials = Regex("""(?:\b(?:mr|mrs|ms|dr|prof|sr|jr|e\.g|i\.e)|\b[A-Z])\.$""",
    RegexOption.IGNORE_CASE)

internal fun transcriptParagraphs(lines: List<TranscriptLine>): List<List<ReadingPart>> {
    val paragraphs = mutableListOf<List<ReadingPart>>()
    val turn = mutableListOf<TranscriptLine>()
    for (line in lines) {
        val prev = turn.lastOrNull()
        if (prev != null && !continuesTurn(prev, line)) {
            paragraphs.addAll(readingParagraphs(turn))
            turn.clear()
        }
        turn.add(line)
    }
    if (turn.isNotEmpty()) paragraphs.addAll(readingParagraphs(turn))
    return paragraphs
}

private fun continuesTurn(prev: TranscriptLine, line: TranscriptLine): Boolean {
    val sameFile = line.clip.file == prev.clip.file
    val run = prev.clip.run
    if (!sameFile && (run == null || line.clip.run !== run || prev.clip.hashMismatch || line.clip.hashMismatch ||
            prev.clip.span == null || line.clip.span == null || prev.clip.span.endUs != line.clip.span.startUs)) return false
    if (run != null && prev.clip.span != null && line.clip.span != null) {
        val prevEnd = prev.clip.span.startUs + prev.end * 1000L
        val nextStart = line.clip.span.startUs + line.start * 1000L
        if (run.discontinuitiesUs().any { it in minOf(prevEnd, nextStart)..maxOf(prevEnd, nextStart) }) return false
    }
    val gap = when {
        line.wall != null && prev.until != null -> line.wall - prev.until
        sameFile -> (line.start - prev.end).toLong()
        else -> (line.clip.span!!.startUs - prev.clip.span!!.startUs) / 1000 + line.start - prev.end
    }
    if (gap !in -250L..1999L) return false
    val voiceGap = if (sameFile && prev.speechEnd != null && line.speechStart != null)
        line.speechStart - prev.speechEnd else 0
    if (voiceGap >= 2000) return false
    val terminal = endsSentence(prev.text)
    if (terminal && maxOf(gap, voiceGap.toLong()) >= 650) return false
    if (prev.speakers == line.speakers) return true
    // Word-level label jitter inside an unfinished sentence should only change its highlight.
    return !terminal && gap < 650 && (prev.displayWords.isNotEmpty() || line.displayWords.isNotEmpty())
}

internal fun sentenceEnds(text: String): List<Int> {
    val iterator = java.text.BreakIterator.getSentenceInstance(java.util.Locale.ROOT)
    iterator.setText(text)
    val ends = mutableListOf<Int>()
    var end = iterator.next()
    while (end != java.text.BreakIterator.DONE) {
        if (end == text.length || !titlesAndInitials.containsMatchIn(text.substring(maxOf(0, end - 24), end).trimEnd()))
            ends.add(end)
        end = iterator.next()
    }
    return ends
}

private fun endsSentence(text: String): Boolean {
    val end = text.trimEnd { it.isWhitespace() || it in "”’）)]»\"" }
    return end.lastOrNull() in listOf('.', '!', '?', '。', '！', '？') &&
        !titlesAndInitials.containsMatchIn(end.takeLast(24))
}

private fun readingParagraphs(turn: List<TranscriptLine>): List<List<ReadingPart>> {
    val body = StringBuilder()
    val ends = IntArray(turn.size)
    val starts = IntArray(turn.size)
    val pauses = sortedSetOf<Int>()
    for ((index, line) in turn.withIndex()) {
        val text = line.text
        val previous = turn.getOrNull(index - 1)
        if (line.windowStartMs == null || previous?.clip != line.clip || previous.windowStartMs != line.windowStartMs)
            body.append(paragraphSeparator(body, text))
        starts[index] = body.length
        for ((previous, next) in line.displayWords.zipWithNext()) {
            val gap = next.startMs - previous.endMs
            if (gap >= 2000 || (gap >= 650 && endsSentence(text.substring(maxOf(0, previous.until - 24), previous.until)))) {
                pauses.add(body.length + next.from)
            }
        }
        body.append(text)
        ends[index] = body.length
    }
    if (body.isEmpty()) return listOf(turn.map { ReadingPart(it, "") })

    val joined = body.toString()
    val result = mutableListOf<List<ReadingPart>>()
    var start = 0
    var lineIndex = 0
    val boundaries = sentenceEnds(joined).toSet()
    var sentenceCount = 0
    for (end in (boundaries + pauses).sorted()) {
        if (end in boundaries) sentenceCount++
        if (end == joined.length || end in pauses || end - start >= 120 || sentenceCount >= 3) {
            sentenceCount = 0
            val parts = mutableListOf<ReadingPart>()
            while (start < end) {
                val until = minOf(end, ends[lineIndex])
                if (until > start) {
                    val piece = joined.substring(start, until)
                    // Sentence iterators may attach the separator before the next window to this sentence.
                    if (piece.isNotBlank()) parts.add(ReadingPart(turn[lineIndex], piece, start - starts[lineIndex]))
                }
                start = until
                if (start == ends[lineIndex]) lineIndex++
            }
            if (parts.isNotEmpty()) result.add(parts)
        }
    }
    return result
}

internal fun paragraphSeparator(left: CharSequence, right: String): String {
    val a = left.lastOrNull() ?: return ""
    val b = right.firstOrNull() ?: return ""
    if (a == '.' && b.isDigit() && left.getOrNull(left.length - 2)?.isDigit() == true) return ""
    return if (a.code < 256 && b.code < 256 && !a.isWhitespace() && !b.isWhitespace() &&
        (b.isLetterOrDigit() || b == '"')) " " else ""
}

internal fun sourceTime(ms: Int): String {
    val sec = ms / 1000
    return "%d:%02d:%02d".format(java.util.Locale.ROOT, sec / 3600, sec / 60 % 60, sec % 60)
}
