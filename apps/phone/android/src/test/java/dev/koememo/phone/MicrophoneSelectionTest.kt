package dev.koememo.phone

import dev.koememo.phone.recording.infrastructure.PhoneMicrophone
import dev.koememo.phone.recording.infrastructure.selectedMicrophone
import org.junit.Assert.*
import org.junit.Test

class MicrophoneSelectionTest {
    private val phone = PhoneMicrophone(1, false)
    private val headset = PhoneMicrophone(2, true, "Headset")

    @Test fun explicitHeadsetDoesNotFallBackToBuiltinOrAReusedId() {
        assertNull(selectedMicrophone(listOf(phone), 1, "Headset"))
        assertNull(selectedMicrophone(listOf(phone, headset), 2, "Other"))
        assertNull(selectedMicrophone(listOf(phone, headset, headset.copy(id = 3)), 4, "Headset"))
        assertEquals(headset, selectedMicrophone(listOf(phone, headset), 4, "Headset"))
        assertEquals(phone, selectedMicrophone(listOf(phone, headset), -1, null))
    }
}
