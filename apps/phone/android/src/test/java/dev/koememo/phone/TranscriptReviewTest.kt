package dev.koememo.phone

import dev.koememo.phone.speakers.domain.SpeakerTurn
import dev.koememo.phone.transcription.domain.*
import dev.koememo.phone.transcription.infrastructure.timedParts
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TranscriptReviewTest {
    @Test fun correctionRequiresConsentAndOriginalMatch() {
        val text = "贴好三色假签。"
        val pairs = TranscriptReview.parse(text, """[["三色假签","三色价签"]]""")
        assertEquals(pairs, TranscriptReview.parse(text, """["三色假签","三色价签"]"""))
        assertEquals(text, TranscriptReview.render(text, pairs))
        val accepted = pairs.map { it.copy(accepted = true) }
        assertEquals("贴好三色价签。", TranscriptReview.render(text, accepted))
        val row = JSONObject().put("source", text).put("pairs", JSONArray(accepted.map { it.json() }))
        assertTrue(TranscriptReview.changes(row, "这是假签。").isEmpty())
        assertEquals(accepted, TranscriptReview.changes(row, text))
        assertTrue(TranscriptReview.parse("三色假签、三色假签", """[["三色假签","三色价签"]]""").isEmpty())
        assertTrue(TranscriptReview.parse("这是假签。", """["这是假签。","这是假签。"]""").isEmpty())
    }

    @Test fun twoPhoneticMatchesCanApplyWithoutAGlossary() {
        val pair = requireNotNull(AutomaticCorrection.candidate("三色假签", "三色价签"))
        val readings = mapOf("假" to "jiǎ", "价" to "jià", "水" to "shuǐ")
        assertTrue(AutomaticCorrection.confirm(pair, pair, readings::getValue))
        assertFalse(AutomaticCorrection.confirm(pair, null, readings::getValue))
        val unrelated = pair.copy(after = "水")
        assertFalse(AutomaticCorrection.confirm(unrelated, unrelated, readings::getValue))
        val number = WordChange(0, "十", "石")
        assertFalse(AutomaticCorrection.confirm(number, number) { "shi" })
        assertNull(AutomaticCorrection.candidate("伪造的假签", "伪造的假签"))
        assertNull(AutomaticCorrection.candidate("原价 50 元", "原价 80 元"))
    }

    @Test fun contextStaysBoundedAndMixedLanguageRoundTripsAcrossChunks() {
        val text = "三色假签🎧English".repeat(100)
        val requests = reviewPrompts(text, List(3) { "前".repeat(150) }, List(3) { "后".repeat(150) },
            List(32) { "术语".repeat(20) }) { "pīn ".repeat(200) }
        assertEquals(text, requests.joinToString("") { it.target })
        assertTrue(requests.all { it.prompt.toByteArray().size <= 3500 && text.startsWith(it.target, it.offset) })
        assertFalse(reviewPrompts("word", emptyList(), emptyList(), listOf("private term"), null).single().prompt.contains("private term"))
    }

    @Test fun realTimingCanSplitTwoVoicesWhileAWindowAloneCannot() {
        val text = "早。你好"
        val result = RecognitionResult.aligned(text, arrayOf("早", "你好"), floatArrayOf(0f, 0.6f),
            floatArrayOf(.3f, .3f), 1000)
        val turns = listOf(SpeakerTurn(0, 400, 1), SpeakerTurn(500, 1000, 2))
        val parts = timedParts(result.window(0, 1000), 0, 1000, turns, JSONObject())
        assertEquals(listOf(0, 600), parts.map { it.start })
        assertEquals(text, parts.joinToString("") { it.text })
        val protected = JSONObject().put("0", JSONObject().put("source", text).put("end", 900).put("text", "校订"))
        assertEquals(1, timedParts(result.window(0, 1000), 0, 1000, turns, protected).size)
        val plain = RecognitionResult.aligned(text, arrayOf("不匹配"), floatArrayOf(0f), floatArrayOf(.5f), 1000)
        assertEquals(listOf(TimedText(text, 0, 1000)), timedParts(plain.window(0, 1000), 0, 1000, turns, JSONObject()))
    }
}
