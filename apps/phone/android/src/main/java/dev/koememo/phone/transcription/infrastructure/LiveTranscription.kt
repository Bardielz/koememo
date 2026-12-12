package dev.koememo.phone.transcription.infrastructure

import android.content.Context
import dev.koememo.asr.streaming.PcmFormat
import androidx.lifecycle.MutableLiveData
import dev.koememo.phone.transcription.application.LiveCaptionSession
import dev.koememo.phone.transcription.domain.*
import dev.watchmemory.recording.infrastructure.audio.PcmInput
import java.io.File
import java.nio.ByteBuffer

internal class LiveTranscription(context: Context, dir: File, publish: (LiveCaption) -> Unit = { display.postValue(it) }) : AutoCloseable {
    companion object {
        val display = MutableLiveData<LiveCaption>()
        const val RATE = LiveCaptionSession.RATE
    }
    private val app = context.applicationContext
    private val choice = LiveAsrEngine.selected(app)
    private val journal = CaptionJournal(dir, choice?.key ?: LiveModel.ID)
    private val onCaption = publish
    private var session: LiveCaptionSession? = null

    fun tap(mic: PcmInput): PcmInput {
        check(session == null)
        val stream = LiveCaptionSession({ emit -> LiveAsrEngine.open(app, emit, choice) }, journal::append, onCaption,
            { android.util.Log.w("KoeMemoLiveASR", "Streaming recognizer stopped: ${it.javaClass.simpleName}") },
            PcmFormat(mic.sampleRate, mic.channels))
        session = stream
        return object : PcmInput by mic {
            override fun read(buffer: ByteArray) = mic.read(buffer).also { size ->
                if (size > 0 && size % (mic.channels * 2) == 0) stream.offer(buffer, size)
            }
            // The encoder falls back to its array input when this optional path is unavailable.
            override fun readDirect(buffer: ByteBuffer, length: Int): Int? = null
        }
    }

    fun finishInput() { session?.finishInput() }
    override fun close() { session?.close() }
}
