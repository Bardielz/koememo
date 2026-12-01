package dev.koememo.phone

import dev.koememo.phone.sessions.domain.*
import dev.koememo.sync.PlaybackSpan
import dev.koememo.sync.RunTimeline
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class RecordingHealthTest {
    @Test fun clipAndMergeOverlappingExerciseRecordsWithinOneRun() {
        val intervals = listOf(0L to 20L, 5L to 11L, 18L to 27L, 28L to 40L, 35L to 60L)
        val walks = intervals.map { (a,b) -> Workout(WorkoutKind.WALK, HealthInterval(a,b)) }
        assertEquals(mapOf(WorkoutKind.WALK to 19L), workoutDurations(HealthInterval(10,30), walks))
    }

    @Test fun stepFallbackRequiresOneSourceAndWholeNonoverlappingIntervals() {
        val period = HealthInterval(10, 50)
        val a = StepInterval(HealthInterval(10, 20), 12, "watch")
        val b = StepInterval(HealthInterval(20, 40), 19, "watch")
        assertEquals(31L, unambiguousSteps(period, listOf(b, a)))
        assertNull(unambiguousSteps(period, emptyList()))
        assertNull(unambiguousSteps(period, listOf(a, b.copy(source = "phone"))))
        assertNull(unambiguousSteps(period, listOf(a, a)))
        assertNull(unambiguousSteps(period, listOf(a.copy(time = HealthInterval(5, 15)))))
    }

    @Test fun sentenceCannotInheritPulseDuringOmittedSilenceOrFromAnotherRun() {
        val run = RunTimeline(1000, 1000, 10000)
        run.anchor(1_000_000_000, 0)
        run.gate("pause", 100, 0, 0)
        run.gate("resume", 200, 100, 0)
        val span = PlaybackSpan("a.aac", 0, 200000, "digest")
        run.spans.add(span)
        val clip = SessionClip(File(span.file), "digest", run, span, false)
        val readings = listOf(9999L, 10010L, 10150L, 10210L, 10300L).map { Pulse(it, 72) }
        val data = RecordingHealth(emptyMap(), null, readings)
        assertEquals(listOf(readings[1], readings[3]), data.samplesForAudio(clip, 0, 200))
        assertTrue(data.samplesForAudio(clip.copy(hashMismatch = true), 0, 200).isEmpty())
        assertTrue(data.samplesForAudio(clip.copy(run = null), 0, 200).isEmpty())
    }
}
