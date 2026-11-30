package dev.koememo.phone.transcription.domain

/** A reader position is independent of filters, display order and corrected wording. */
internal data class ParagraphBookmark(
    val key: String, val file: String?, val hash: String?, val mediaMs: Int?, val excerpt: String
)

internal fun ManuscriptRow.bookmark(excerpt: String): ParagraphBookmark = when (this) {
    is ManuscriptRow.Caption -> {
        val slice = value.audio.firstOrNull()
        val line = value.line
        ParagraphBookmark("caption/${line.kind}/${line.start}/${line.end}", slice?.clip?.file?.name,
            slice?.clip?.hash, slice?.let { (it.fromUs / 1000).toInt() }, excerpt)
    }
    is ManuscriptRow.Paragraph -> parts.first().let { part ->
        val line = part.line
        val word = line.displayWords.firstOrNull {
            it.until > part.sourceOffset && it.from < part.sourceOffset + part.text.length
        }
        val start = word?.startMs ?: (line.speechStart ?: line.start).takeIf { part.sourceOffset <= 0 }
        ParagraphBookmark("source/${line.clip.file.name}/${line.clip.hash}/${line.start}/${part.sourceOffset}",
            line.clip.file.name, line.clip.hash, start.takeUnless { line.clip.hashMismatch }, excerpt)
    }
}

/** Reconcile a live caption replaced by offline text, or text regrouped after an edit,
 * only when one current paragraph covers the same verified audio position. */
internal fun locateBookmarks(rows: List<ManuscriptRow>, bookmarks: List<ParagraphBookmark>): Map<String, Int> {
    if (bookmarks.isEmpty()) return emptyMap()
    val exact = rows.mapIndexed { i, row -> row.bookmark("").key to i }.groupBy({ it.first }, { it.second })
    return buildMap {
        for (mark in bookmarks) {
            val index = exact[mark.key]?.singleOrNull() ?: mark.mediaMs?.let { ms ->
                rows.indices.singleOrNull { i ->
                    when (val row = rows[i]) {
                        is ManuscriptRow.Caption -> row.value.audio.any { slice ->
                            slice.clip.file.name == mark.file && slice.clip.hash == mark.hash && !slice.clip.hashMismatch &&
                                ms * 1000L in slice.fromUs until slice.untilUs
                        }
                        is ManuscriptRow.Paragraph -> row.parts.any { part ->
                            val line = part.line
                            if (line.clip.hashMismatch || line.clip.file.name != mark.file || line.clip.hash != mark.hash) false
                            else if (line.displayWords.isNotEmpty()) line.displayWords.any { word ->
                                word.until > part.sourceOffset && word.from < part.sourceOffset + part.text.length &&
                                    ms in word.startMs until word.endMs
                            }
                            else part.sourceOffset <= 0 && part.sourceOffset + part.text.length >= line.text.length &&
                                ms in (line.speechStart ?: line.start) until (line.speechEnd ?: line.end)
                        }
                    }
                }
            }
            if (index != null) put(mark.key, index)
        }
    }
}
