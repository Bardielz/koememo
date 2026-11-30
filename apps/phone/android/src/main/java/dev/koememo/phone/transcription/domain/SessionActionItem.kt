package dev.koememo.phone.transcription.domain

/** Offset is local to the identified audio file, even when the quote crosses a window. */
internal data class ActionSource(val file: String, val hash: String, val offsetMs: Int, val wallMs: Long?,
                                 val quote: String, val speaker: String)
internal data class SessionActionItem(val source: ActionSource, val title: String, val owner: String,
                                     val due: String, val confirmed: Boolean = false, val dismissed: Boolean = false) {
    val key get() = listOf(source.file, source.hash, source.offsetMs, source.quote).joinToString("\u001f")
}

internal object SessionCommitments {
    private val chinese = Regex("""(?:^|[，,：:\s])(?:我(?:们)?|这件事我)(?:来|会|负责|保证|答应|打算|准备|今天|明天|后天|周[一二三四五六日天]|下周|稍后|待会|回头|下班前|下午|上午|晚上|月底|这周|把|给你)""")
    private val english = Regex("""\b(?:I|we)(?:['’]ll| will| promise to| undertake to)\s+""", RegexOption.IGNORE_CASE)
    private val uncertain = Regex("""[?？]|(?:要是|如果|也许|可能|不一定|会不会|能不能|不会|不打算|已经|做好了|完成了|发过了)|\b(?:if|maybe|not|won['’]t)\b""", RegexOption.IGNORE_CASE)
    private val deadline = Regex("""(?:今天|明天|后天|(?:这|下)?(?:星期|周)[一二三四五六日天]|下周|月底)(?:上午|下午|晚上)?(?:[零一二三四五六七八九十两\d]+点(?:半)?)?(?:前|之前)?|\b(?:today|tomorrow|(?:next\s+)?(?:Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday))\b""", RegexOption.IGNORE_CASE)

    private fun candidate(source: ActionSource): SessionActionItem? {
        val quote = source.quote
        if (uncertain.containsMatchIn(quote) || !(chinese.containsMatchIn(quote) || english.containsMatchIn(quote))) return null
        // A temporal expression alone ("我周五不在") does not express a commitment.
        if (!english.containsMatchIn(quote) && !actionVerb.containsMatchIn(quote)) return null
        return SessionActionItem(source, quote, source.speaker, deadline.find(quote)?.value.orEmpty())
    }

    private val actionVerb = Regex("负责|安排|联系|跟进|确认|提交|准备|处理|完成|整理|检查|通知|回复|发给|发送|发你|发一|交付|提供|更新|修改|预订|预定|预约|打电话|买|带来|寄|还给|付款|报名|写|交给|核对|回电")

    fun extract(rows: List<ManuscriptRow>): List<SessionActionItem> = buildList {
        for (row in rows) when (row) {
            is ManuscriptRow.Caption -> {
                val c = row.value
                val first = c.audio.firstOrNull() ?: continue
                val text = c.edited ?: c.repair ?: c.line.text
                if (c.line.kind != "sentence" && c.repair == null && c.edited == null) continue
                sentences(text) { quote, _, _ ->
                    val source = ActionSource(first.clip.file.name, first.clip.hash, (first.fromUs / 1000).toInt(),
                        c.wall, quote, c.speaker.takeIf { c.speakerId != null }.orEmpty())
                    candidate(source)?.let(::add)
                }
            }
            is ManuscriptRow.Paragraph -> {
                val text = StringBuilder()
                val starts = row.parts.mapIndexed { index, part ->
                    val prev = row.parts.getOrNull(index - 1)?.line
                    if (prev != null && (part.line.windowStartMs == null || prev.clip != part.line.clip || prev.windowStartMs != part.line.windowStartMs))
                        text.append(paragraphSeparator(text, part.text))
                    text.length.also { text.append(part.text) }
                }
                sentences(text.toString()) { quote, start, end ->
                    val parts = row.parts.indices.filter { starts[it] < end && starts[it] + row.parts[it].text.length > start }
                    val i = parts.firstOrNull() ?: return@sentences
                    val part = row.parts[i]
                    val line = part.line
                    if (line.clip.hashMismatch) return@sentences
                    val pos = start - starts[i] + part.sourceOffset
                    val ms = line.displayWords.firstOrNull { pos in it.from until it.until }?.startMs ?: line.start
                    val voices = parts.map { row.parts[it].line }.map { it.intervalSpeakerId to it.speaker }.distinct()
                    val speaker = voices.singleOrNull()?.takeIf { it.first != null }?.second.orEmpty()
                    candidate(ActionSource(line.clip.file.name, line.clip.hash, ms, line.clip.run?.timeAt(line.clip.file.name, ms.toLong()),
                        quote, speaker))?.let(::add)
                }
            }
        }
    }.distinctBy { it.key }

    private inline fun sentences(text: String, visit: (String, Int, Int) -> Unit) {
        var from = 0
        for (end in sentenceEnds(text)) {
            while (from < end && text[from].isWhitespace()) from++
            if (from < end) visit(text.substring(from, end).trimEnd(), from, end)
            from = end
        }
    }
}
