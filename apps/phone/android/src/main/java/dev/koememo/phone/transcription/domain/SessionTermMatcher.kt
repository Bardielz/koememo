package dev.koememo.phone.transcription.domain

import java.text.Normalizer
import java.util.Locale

/** Match one interior ASR substitution between unchanged characters of a confirmed session term. */
internal class SessionTermMatcher(terms: List<String>, private val romanize: (String) -> String) {
    private val glossary = terms.filter { it.length in 3..40 && it.all(::han) }.distinct()
    private val readings = mutableMapOf<Char, String>()

    fun changes(text: String): List<WordChange> {
        val matches = mutableListOf<WordChange>()
        val exact = mutableListOf<IntRange>()
        for (term in glossary) {
            var at = text.indexOf(term.first())
            while (at >= 0 && at + term.length <= text.length) {
                val end = at + term.length
                if (text.startsWith(term, at)) exact += at until end
                else if (text[end - 1] == term.last()) {
                    val mismatch = term.indices.singleOrNull { text[at + it] != term[it] }
                    if (mismatch != null && near(text[at + mismatch], term[mismatch])) {
                        matches += WordChange(at, text.substring(at, end), term, accepted = true, automatic = true)
                    }
                }
                at = text.indexOf(term.first(), at + 1)
            }
        }
        return matches.filter { candidate ->
            exact.none { candidate.offset <= it.last && candidate.offset + candidate.before.length > it.first } &&
                matches.none { it !== candidate && it.overlaps(candidate) }
        }.sortedBy { it.offset }
    }

    private fun near(a: Char, b: Char): Boolean {
        if (!han(a) || a in guardedChars || b in guardedChars) return false
        fun reading(c: Char) = readings.getOrPut(c) {
            Normalizer.normalize(romanize(c.toString()), Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "").trim().lowercase(Locale.ROOT)
        }
        val x = reading(a)
        val y = reading(b)
        if (x.isEmpty() || y.isEmpty()) return false
        return x == y || (x.length > 1 && x.first() in "gkh" && y.first() in "gkh" && x.drop(1) == y.drop(1))
    }

    companion object {
        private const val guardedChars = "零〇一二两三四五六七八九十百千万亿点负第不没无非未"
        private fun han(c: Char) = Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN
    }
}

internal fun WordChange.overlaps(other: WordChange) =
    offset < other.offset + other.before.length && other.offset < offset + before.length
