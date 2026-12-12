package dev.koememo.phone.speakers.infrastructure

import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import io.github.bardielz.fieldsignalkit.speech.FunVad
import dev.koememo.phone.speakers.application.SpeakerEngine
import dev.koememo.phone.speakers.domain.SpeakerProfiles
import dev.koememo.phone.speakers.domain.SpeakerTurn
import java.io.File
import java.util.concurrent.CancellationException
import io.github.bardielz.fieldsignalkit.speech.clusterCenters
import io.github.bardielz.fieldsignalkit.speech.funSpeakerClusters

internal class FunSpeakerAnalysis(dir: File) : SpeakerEngine {
    private val vad = File(dir, "fsmn-vad.gguf").path
    private val speech = FloatArray(24_000)
    private val extractor = SpeakerEmbeddingExtractor(config = SpeakerEmbeddingExtractorConfig(
        model = File(dir, "3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx").path,
        numThreads = 2, provider = "cpu"))

    override fun window(pcm: FloatArray, offset: Int, profiles: SpeakerProfiles, cancelled: () -> Boolean): List<SpeakerTurn> {
        val times = FunVad.detect(vad, pcm)
        val chunks = mutableListOf<SpeakerTurn>()
        val embeddings = mutableListOf<FloatArray>()
        for (i in times.indices step 2) {
            val start = times[i].coerceIn(0, pcm.size / 16)
            val end = times[i + 1].coerceIn(start, pcm.size / 16)
            // FunASR sv_chunk uses 1.5 s windows, a 0.75 s stride and a right-aligned tail.
            var from = start
            while (from < end) {
                if (cancelled()) throw CancellationException()
                val until = minOf(from + 1500, end)
                val left = maxOf(start, until - 1500)
                pcm.copyInto(speech, 0, left * 16, until * 16)
                speech.fill(0f, (until - left) * 16)
                val stream = extractor.createStream()
                try {
                    stream.acceptWaveform(speech, 16000)
                    stream.inputFinished()
                    check(extractor.isReady(stream)) { "CAM++ 未能提取声音特征" }
                    val vector = extractor.compute(stream)
                    check(vector.isNotEmpty() && vector.all { it.isFinite() } && vector.any { it != 0f }) {
                        "CAM++ 返回了无效的声音特征"
                    }
                    embeddings.add(vector)
                } finally { stream.release() }
                chunks.add(SpeakerTurn(offset + left, offset + until, 0))
                if (until == end) break
                from += 750
            }
        }
        val labels = funSpeakerClusters(embeddings)
        val ids = profiles.assign(clusterCenters(embeddings, labels))
        return smoothTurns(chunks.mapIndexed { i, turn -> turn.copy(id = ids[labels[i]] ?: 0) })
    }

    override fun close() = extractor.release()
}

private fun merged(turns: List<SpeakerTurn>): MutableList<SpeakerTurn> {
    val result = mutableListOf<SpeakerTurn>()
    for (turn in turns) {
        val last = result.lastOrNull()
        if (last != null && last.id == turn.id && turn.start <= last.end) {
            result[result.lastIndex] = last.copy(end = maxOf(last.end, turn.end))
        } else result.add(turn)
    }
    return result
}

private fun smoothTurns(chunks: List<SpeakerTurn>): List<SpeakerTurn> {
    val turns = merged(chunks)
    for (i in 1 until turns.size) {
        val previous = turns[i - 1]
        val next = turns[i]
        if (previous.end > next.start) {
            val split = (previous.end + next.start) / 2
            turns[i - 1] = previous.copy(end = split)
            turns[i] = next.copy(start = split)
        }
    }
    if (turns.size < 2) return turns
    for ((i, t) in turns.withIndex()) if (t.end - t.start < 700) {
        val before = turns.getOrNull(i - 1)
        val after = turns.getOrNull(i + 1)
        val nearest = when {
            before == null -> after!!
            after == null -> before
            t.start - before.end <= after.start - t.end -> before
            else -> after
        }
        turns[i] = t.copy(id = nearest.id)
    }
    return merged(turns)
}
