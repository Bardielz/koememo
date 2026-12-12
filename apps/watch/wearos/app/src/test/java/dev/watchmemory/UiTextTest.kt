package dev.watchmemory

import dev.watchmemory.recording.infrastructure.storage.*
import dev.watchmemory.recording.infrastructure.opus.*
import dev.watchmemory.recording.presentation.recording.UiText

import org.junit.Assert.*
import org.junit.Test

class UiTextTest {
    @Test fun localClockWaitsForFramesAndUsesElapsedRunTime() {
        assertNull(UiText.recordingSeconds(true, 0, 101, 1000))
        assertNull(UiText.recordingSeconds(false, 100, 101, 2000))
        assertNull(UiText.recordingSeconds(true, 100, 0, 2000))
        assertEquals(0L, UiText.recordingSeconds(true, 100, 101, 200))
        assertEquals(3661L, UiText.recordingSeconds(true, 100, 101, 3661222))
    }

    @Test fun batteryPercentIsLiteralAndNeverParsedAsFormatInstruction() {
        for (battery in listOf(0, 35, 100)) {
            val text = UiText.deviceStats(battery, 1_500_000_000)
            assertTrue(text.contains("$battery%"))
            assertTrue(text.contains("1500"))
        }
    }
}
