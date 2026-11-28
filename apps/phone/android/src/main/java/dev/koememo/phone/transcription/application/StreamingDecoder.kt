package dev.koememo.phone.transcription.application

/** A single continuous utterance stream, owned by one worker. */
internal interface StreamingDecoder : AutoCloseable {
    fun accept(pcm: FloatArray)
    fun drain()
    fun finishInput()
    fun text(): String
    fun endpoint(): Boolean
    fun nextSentence()
    fun restart()
}
