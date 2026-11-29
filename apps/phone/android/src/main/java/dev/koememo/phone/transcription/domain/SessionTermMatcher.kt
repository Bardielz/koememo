package dev.koememo.phone.transcription.domain

import java.text.Normalizer
import java.util.Locale

/** Each line is a confirmed spelling, optionally followed by explicit ASR aliases. */
internal data class SessionTerm(val spelling: String, val aliases: List<String>) {
    companion object {
        fun parse(line: String): SessionTerm? {
            val pair = line.split('=', '＝', limit = 2)
            val spelling = pair.first().trim()
            val aliases = pair.getOrNull(1)?.split(',', '，')?.map { it.trim() }.orEmpty()
            if ((aliases + spelling).any { it.isEmpty() || it.length > 40 }) return null
            return SessionTerm(spelling, aliases.distinct().filter { it != spelling })
        }
    }
}

internal class SessionTermMatcher(terms: List<String>, private val romanize: (String) -> String) {
    private val glossary = terms.mapNotNull(SessionTerm::parse)
    private val readings = mutableMapOf<Char, String>()

    fun changes(text: String): List<WordChange> {
        val candidates = mutableSetOf<WordChange>()
        val exact = mutableListOf<IntRange>()
        for ((term, aliases) in glossary) {
            for (alias in aliases) {
                var at = text.indexOf(alias, ignoreCase = true)
                while (at >= 0) {
                    val end = at + alias.length
                    val before = text.substring(at, end)
                    if (before != term && wordBoundary(text, at, end)) {
                        val safe = alias.codePointCount(0, alias.length) >= 2 &&
                            before.filter(::meaningSensitive) == term.filter(::meaningSensitive)
                        candidates += WordChange(at, before, term, accepted = safe, automatic = safe)
                    }
                    at = text.indexOf(alias, at + 1, ignoreCase = true)
                }
            }
            val phonetic = term.length >= 3 && term.all(::han)
            var at = text.indexOf(term.first())
            while (at >= 0 && at + term.length <= text.length) {
                val end = at + term.length
                if (text.startsWith(term, at) && wordBoundary(text, at, end)) exact += at until end
                else if (phonetic && text[end - 1] == term.last()) {
                    val mismatch = term.indices.singleOrNull { text[at + it] != term[it] }
                    if (mismatch != null && near(text[at + mismatch], term[mismatch])) {
                        candidates += WordChange(at, text.substring(at, end), term, accepted = true, automatic = true)
                    }
                }
                at = text.indexOf(term.first(), at + 1)
            }
        }
        val matches = candidates.sortedBy { it.offset }
        return matches.filter { candidate ->
            exact.none { candidate.offset <= it.last && candidate.offset + candidate.before.length > it.first } &&
                matches.none { it !== candidate && it.overlaps(candidate) }
        }
    }

    // Latin aliases must be whole tokens; Chinese speech can sit directly next to a Latin name.
    private fun wordBoundary(text: String, start: Int, end: Int): Boolean {
        fun word(c: Char) = Character.UnicodeScript.of(c.code) == Character.UnicodeScript.LATIN || c.isDigit() || c == '_'
        return !(start > 0 && word(text[start]) && word(text[start - 1])) &&
            !(end < text.length && word(text[end - 1]) && word(text[end]))
    }

    private fun meaningSensitive(c: Char) = c in guardedChars || c.isDigit()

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
