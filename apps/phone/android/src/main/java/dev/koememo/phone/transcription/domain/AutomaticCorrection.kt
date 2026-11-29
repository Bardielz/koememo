package dev.koememo.phone.transcription.domain

import java.text.Normalizer
import java.util.Locale

internal object AutomaticCorrection {
    fun prompt(target: String, context: String, secondPass: Boolean = false): String {
        val instruction = if (secondPass)
            "为听写员校对一句原话。先结合上下文推断说的是什么物品或动作，再检查同音别字。只输出目标的正确写法。例如在软件测试语境中，无线调式应写作无线调试。保持其他字符不动。只需直接给出文字。"
        else "你是中文语音转写校对员。根据谈话主题和上下句，恢复目标片段中被误识为同音或近音字的词。原话可能没有错误。保留目标片段的措辞、语言与长度，只输出校正后的目标片段。不要解释。"
        fun data(s: String) = s.replace("<", "＜")
        return "<|turn>system\n$instruction<turn|>\n<|turn>user\n上下文：${data(context)}\n目标片段：${data(target)}<turn|>\n<|turn>model\n"
    }

    fun candidate(source: String, response: String): WordChange? {
        val text = response.trim()
        if (source.length != text.length) return null
        val changes = source.indices.filter { source[it] != text[it] }
        if (changes.isEmpty() || changes.size > 2 || changes.last() - changes.first() != changes.size - 1) return null
        val from = changes.first()
        val until = changes.last() + 1
        val a = source.substring(from, until)
        val b = text.substring(from, until)
        if (!(a + b).all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) return null
        return WordChange(from, a, b)
    }

    /** The second generation sees the same source and no proposed replacement. */
    fun confirm(pair: WordChange, second: WordChange?, reading: (String) -> String): Boolean {
        if (pair != second || (pair.before + pair.after).any { it in "零〇一二两三四五六七八九十百千万亿点负第不没无非未" }) return false
        fun syllables(s: String) = Normalizer.normalize(reading(s), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").trim().lowercase(Locale.ROOT)
        return syllables(pair.before) == syllables(pair.after)
    }
}
