package dev.koememo.phone.transcription

import android.content.Context
import androidx.lifecycle.MutableLiveData
import dev.koememo.phone.R
import dev.koememo.phone.transcription.application.LiveCaptionSession
import dev.koememo.phone.transcription.domain.*
import dev.koememo.phone.transcription.infrastructure.*
import dev.watchmemory.recording.infrastructure.audio.PcmInput
import java.io.File
import java.nio.ByteBuffer

internal fun LiveLine.label(context: Context) = when (kind) {
    "gap" -> context.getString(R.string.live_gap)
    "error" -> context.getString(R.string.live_failed)
    else -> text
}

internal fun LiveCaption.label(context: Context): String = when (notice) {
    CaptionStatus.LOADING -> context.getString(R.string.live_loading)
    CaptionStatus.LISTENING -> context.getString(R.string.live_listening)
    CaptionStatus.EMPTY -> context.getString(R.string.live_empty)
    CaptionStatus.FAILED -> context.getString(R.string.live_failed)
    null -> listOfNotNull(last?.label(context), draft.takeIf(String::isNotEmpty)).joinToString("\n")
}

internal class LiveTranscription(context: Context, dir: File, publish: (LiveCaption) -> Unit = { display.postValue(it) }) : AutoCloseable {
    companion object {
        val display = MutableLiveData<LiveCaption>()
        const val RATE = LiveCaptionSession.RATE
    }
    private val session = LiveCaptionSession({ LiveModel.open(context) }, CaptionJournal(dir)::append, publish) {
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
