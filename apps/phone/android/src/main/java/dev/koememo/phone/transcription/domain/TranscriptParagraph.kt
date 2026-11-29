package dev.koememo.phone.transcription.domain

import dev.koememo.phone.sessions.domain.SessionClip
import dev.koememo.sync.ContextWindow

internal data class TranscriptLine(val clip: SessionClip, val start: Int, val end: Int, val original: String,
                                   val edit: String?, val speakers: List<Int>, val speaker: String,
                                   val wall: Long?, val until: Long?, val sensorWindow: ContextWindow?,
                                   val speechStart: Int? = null, val speechEnd: Int? = null,
                                   val changes: List<WordChange> = emptyList()) {
    val text get() = edit ?: TranscriptReview.render(original, changes)
    val confirmedText get() = edit ?: TranscriptReview.render(original, changes.filterNot { it.automatic })
}

/** Visible text may occupy part of a source window. Playback and edits retain the source identity. */
internal data class ReadingPart(val line: TranscriptLine, val text: String)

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
    val gap = when {
        line.wall != null && prev.until != null -> line.wall - prev.until
        sameFile -> (line.start - prev.end).toLong()
        else -> return false
    }
    val voiceGap = if (sameFile && prev.speechEnd != null && line.speechStart != null)
        line.speechStart - prev.speechEnd else 0
    return line.speakers == prev.speakers && line.speaker == prev.speaker &&
        line.speakers.size <= 1 && gap in -250L..1999L && voiceGap < 2000
}

private fun readingParagraphs(turn: List<TranscriptLine>): List<List<ReadingPart>> {
    val body = StringBuilder()
    val ends = IntArray(turn.size)
    for ((index, line) in turn.withIndex()) {
        val text = line.text
        body.append(paragraphSeparator(body, text)).append(text)
        ends[index] = body.length
    }
    if (body.isEmpty()) return listOf(turn.map { ReadingPart(it, "") })

    val joined = body.toString()
    val sentences = java.text.BreakIterator.getSentenceInstance(java.util.Locale.ROOT)
    sentences.setText(joined)
    val result = mutableListOf<List<ReadingPart>>()
    var start = 0
    var lineIndex = 0
    var end = sentences.next()
    while (end != java.text.BreakIterator.DONE) {
        // Wait for a sentence end once the reading target is reached, even across many ASR windows.
        if (end == joined.length || (end - start >= 120 &&
                !titlesAndInitials.containsMatchIn(joined.substring(maxOf(start, end - 24), end).trimEnd()))) {
            val parts = mutableListOf<ReadingPart>()
            while (start < end) {
                val until = minOf(end, ends[lineIndex])
                if (until > start) {
                    val piece = joined.substring(start, until)
                    // Sentence iterators may attach the separator before the next window to this sentence.
                    if (piece.isNotBlank()) parts.add(ReadingPart(turn[lineIndex], piece))
                }
                start = until
                if (start == ends[lineIndex]) lineIndex++
            }
            if (parts.isNotEmpty()) result.add(parts)
        }
        end = sentences.next()
    }
    return result
}

internal fun paragraphSeparator(left: CharSequence, right: String): String {
    val a = left.lastOrNull() ?: return ""
    val b = right.firstOrNull() ?: return ""
    return if (a.code < 256 && b.code < 256 && !a.isWhitespace() && !b.isWhitespace() &&
        (b.isLetterOrDigit() || b == '"')) " " else ""
}

internal fun sourceTime(ms: Int): String {
    val sec = ms / 1000
    return "%d:%02d:%02d".format(java.util.Locale.ROOT, sec / 3600, sec / 60 % 60, sec % 60)
}
