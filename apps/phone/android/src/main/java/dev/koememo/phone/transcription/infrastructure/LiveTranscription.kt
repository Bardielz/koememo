package dev.koememo.phone.transcription.infrastructure

import android.content.Context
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
    private val session = LiveCaptionSession({ emit -> LiveAsrEngine.open(context, emit) }, CaptionJournal(dir)::append, publish) {
        android.util.Log.w("KoeMemoLiveASR", "Streaming recognizer stopped: ${it.javaClass.simpleName}")
    }

    fun tap(mic: PcmInput): PcmInput = object : PcmInput by mic {
        override fun read(buffer: ByteArray) = mic.read(buffer).also { size ->
            if (size > 0 && size % 2 == 0) session.offer(buffer, size)
        }
        // The encoder falls back to its array input when this optional path is unavailable.
        override fun readDirect(buffer: ByteBuffer, length: Int): Int? = null
    }

    override fun close() = session.close()
}
