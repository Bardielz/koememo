package dev.koememo.phone.presentation

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class TaskMotionTest {
    private fun TaskMotion.snapshot() = dots.map { listOf(it.x, it.y, it.diameter, it.length, it.angle) }

    @Test fun changingDirectionKeepsEveryDotAtItsLastDrawnPosition() {
        for (from in TaskMark.entries) for (to in TaskMark.entries) {
            val motion = TaskMotion()
            motion.change(from, 0, true)
            motion.frame(140)
            val displayed = motion.snapshot()
            motion.change(to, 149, true)
            motion.frame(if (from == to) 140 else 149)
            assertEquals("$from to $to", displayed, motion.snapshot())
        }
    }

    @Test fun everyTransitionFitsTheSameThreeSlotsAndStopsAtRest() {
        for (from in TaskMark.entries) for (to in TaskMark.entries) {
            val motion = TaskMotion()
            motion.change(from, 0, false)
            motion.frame(503)
            motion.change(to, 504, true)
            for (time in 504L..4000L step 13) {
                val running = motion.frame(time)
                if (time >= 900) assertEquals(to.periodMs > 0, running)
                assertEquals(3, motion.dots.size)
                for (dot in motion.dots) {
                    val angle = Math.toRadians(dot.angle.toDouble())
                    assertTrue(dot.diameter >= 0 && dot.length >= 0)
                    assertTrue("$from to $to at $time (x)", abs(dot.x) + (dot.diameter + abs(sin(angle)) * dot.length) / 2 <= 10)
                    assertTrue("$from to $to at $time (y)", abs(dot.y) + (dot.diameter + abs(cos(angle)) * dot.length) / 2 <= 10)
                }
            }
            if (to.periodMs == 0) assertEquals(2, motion.dots.count { it.diameter > 0 })
        }
    }

    @Test fun repeatedProgressDoesNotRestartAndReducedMotionSettlesImmediately() {
        for (mark in TaskMark.entries) {
            val motion = TaskMotion()
            motion.change(mark, 0, false)
            val resting = motion.snapshot()
            motion.frame(500)
            motion.change(mark, 600, true)
            val control = TaskMotion()
            control.change(mark, 0, false)
            control.frame(620)
            motion.frame(620)
            assertEquals(control.snapshot(), motion.snapshot())
            motion.settle()
            assertEquals(resting, motion.snapshot())
        }
    }
}
