package dev.koememo.phone.transcription.domain

import org.json.JSONArray
import org.json.JSONObject

internal data class WordChange(val offset: Int, val before: String, val after: String, val accepted: Boolean = false,
                               val automatic: Boolean = false, val dismissed: Boolean = false) {
    fun json() = JSONObject().put("offset", offset).put("before", before).put("after", after).put("accepted", accepted)
        .put("automatic", automatic).put("dismissed", dismissed)
}

internal object TranscriptReview {
    fun parse(original: String, output: String): List<WordChange> {
        val parsed = JSONArray(output.trim().removePrefix("```json").removeSuffix("```").trim())
        // Some quantized models omit the outer array for a single pair.
        val array = if (parsed.length() == 2 && parsed.opt(0) is String && parsed.opt(1) is String)
            JSONArray().put(parsed) else parsed
        require(array.length() <= 16)
        val changes = mutableListOf<WordChange>()
        for (i in 0 until array.length()) {
            val pair = array.getJSONArray(i)
            require(pair.length() == 2)
            val before = pair.getString(0)
            val after = pair.getString(1)
            val at = original.indexOf(before)
            if (before == after || before.isBlank() || after.isBlank() || before.length > 40 || after.length > 40 ||
                at < 0 || at != original.lastIndexOf(before) || after.any(Char::isISOControl)) continue
            if (changes.none { at < it.offset + it.before.length && at + before.length > it.offset })
                changes.add(WordChange(at, before, after))
        }
        return changes.sortedBy { it.offset }
    }
    fun changes(row: JSONObject?, original: String): List<WordChange> {
        if (row?.optString("source") != original) return emptyList()
        val array = row.optJSONArray("pairs") ?: return emptyList()
        return List(array.length()) { i ->
            val p = array.getJSONObject(i)
            WordChange(p.getInt("offset"), p.getString("before"), p.getString("after"), p.optBoolean("accepted"),
                p.optBoolean("automatic"), p.optBoolean("dismissed"))
        }
    }
    fun render(source: String, changes: List<WordChange>): String {
        val text = StringBuilder(source)
        for (change in changes.filter { it.accepted }.sortedByDescending { it.offset }) {
            if (source.startsWith(change.before, change.offset))
                text.replace(change.offset, change.offset + change.before.length, change.after)
        }
        return text.toString()
    }
}
