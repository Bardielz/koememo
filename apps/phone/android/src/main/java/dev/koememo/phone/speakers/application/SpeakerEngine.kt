package dev.koememo.phone.speakers.application

import dev.koememo.phone.speakers.domain.SpeakerProfiles
import dev.koememo.phone.speakers.domain.SpeakerTurn

internal interface SpeakerEngine : AutoCloseable {
    fun window(pcm: FloatArray, offset: Int, profiles: SpeakerProfiles, cancelled: () -> Boolean): List<SpeakerTurn>
}
