package dev.koememo.phone.transcription.infrastructure.offline

import android.content.Context
import dev.koememo.asr.streaming.AsrText
import dev.koememo.asr.streaming.UtteranceStream
import dev.koememo.phone.playback.infrastructure.readRecordingPcm
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.transcription.application.AsrLanes
import dev.koememo.phone.transcription.domain.CaptionAudio
import dev.koememo.phone.transcription.domain.DistantSpeechEnhancer
import java.util.concurrent.CancellationException

/** Decode the verified source files and feed only the selected gap to the model. */
internal fun repairCaptionGap(context: Context, choice: AsrChoice, slices: List<CaptionAudio>): String =
    AsrLanes.live {
        require(slices.isNotEmpty())
        openRecognizer(context, choice).use { model ->
            val text = mutableListOf<String>()
            for (slice in slices) {
                val enhancer = if (PhoneExperiments.distantSpeech(context)) DistantSpeechEnhancer(UtteranceStream.RATE) else null
                UtteranceStream({ pcm, _ -> AsrText(model.transcribe(pcm, UtteranceStream.RATE)) },
                    { if (it.isFinal && it.text.isNotBlank()) text.add(it.text.trim()) }, drafts = false).use { stream ->
                    val from = slice.fromUs * UtteranceStream.RATE / 1_000_000
                    val until = slice.untilUs * UtteranceStream.RATE / 1_000_000
                    var cursor = 0L
                    readRecordingPcm(slice.clip, finished = { cursor >= until }) { pcm ->
                        if (Thread.currentThread().isInterrupted) throw CancellationException()
                        val a = (from - cursor).coerceIn(0, pcm.size.toLong()).toInt()
                        val b = (until - cursor).coerceIn(0, pcm.size.toLong()).toInt()
                        if (b > a) {
                            val block = pcm.copyOfRange(a, b)
                            enhancer?.process(block)
                            stream.accept(block)
                        }
                        cursor += pcm.size
                    }
                    check(cursor >= until && until > from)
                    stream.finish()
                }
            }
            text.joinToString(" ")
        }
    }
