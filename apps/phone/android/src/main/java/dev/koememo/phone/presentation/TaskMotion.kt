package dev.koememo.phone.presentation

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal enum class TaskMark(val periodMs: Int = 0) {
    PREPARING(1900), SYNC(1200), TRANSCRIBING(1480), SUMMARY(3000),
    PAUSED, INTERRUPTED, COMPLETE
}

/** Positions in a 20 dp square. The same three slots persist across every transition. */
internal class TaskMotion {
    class Dot {
        var x = 0f
        var y = 0f
        var diameter = 0f
        var length = 0f
        var angle = 0f

        fun set(x: Float, y: Float, diameter: Float, length: Float = 0f, angle: Float = 0f) {
            this.x = x
            this.y = y
            this.diameter = diameter
            this.length = length
            this.angle = angle
        }

        fun copyFrom(dot: Dot) = set(dot.x, dot.y, dot.diameter, dot.length, dot.angle)
    }

    val dots = Array(3) { Dot() }.apply { first().diameter = 4.5f }
    private val from = Array(3) { Dot() }
    private val target = Array(3) { Dot() }
    private var began = 0L
    private var duration = 0L
    var mark: TaskMark? = null
        private set

    fun change(next: TaskMark, now: Long, animate: Boolean) {
        if (next == mark) return
        for (i in dots.indices) from[i].copyFrom(dots[i])
        mark = next
        began = now
        duration = if (!animate) 0L else if (next.periodMs == 0) 385L else 340L
        pose(next, 0.0, target)
        if (!animate) settle()
    }

    fun settle() {
        duration = 0
        for (i in dots.indices) dots[i].copyFrom(target[i])
    }

    /** Returns true only when another visible frame is needed. */
    fun frame(now: Long): Boolean {
        val state = mark ?: return false
        val elapsed = (now - began).coerceAtLeast(0)
        if (elapsed < duration) {
            val progress = elapsed.toFloat() / duration
            for (i in dots.indices) {
                val t = progress - (i - 1) * .23f * progress * (1 - progress)
                val v = 1 - t
                val u = 1 - v * v * v * (1 + 3 * t)
                arc(dots[i], from[i], target[i], u.coerceIn(0f, 1f), if (i == 0) 1 else -1)
            }
            return true
        }
        if (state.periodMs == 0) {
            settle()
            return false
        }
        val age = (elapsed - duration).toDouble()
        pose(state, age - 100 * (1 - exp(-age / 100)), dots)
        return true
    }

    // A quadratic Bezier bends around the chord midpoint; no intermediate stop at the centre.
    private fun arc(dot: Dot, a: Dot, b: Dot, u: Float, side: Int) {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val v = 1 - u
        val bend = side * 2 * u * v * min(.56f, 4.3f / max(.001f, hypot(dx, dy)))
        val stretch = if (b.length > a.length) u * u * (2 - u) else 1 - v * v * (2 - v)
        dot.set(a.x + dx * u - dy * bend, a.y + dy * u + dx * bend,
            a.diameter * v + b.diameter * u, a.length + (b.length - a.length) * stretch,
            a.angle * v + b.angle * u)
    }

    private fun pose(state: TaskMark, age: Double, out: Array<Dot>) {
        if (state.periodMs == 0) {
            out[1].set(0f, 0f, 0f)
            when (state) {
                TaskMark.PAUSED -> {
                    out[0].set(-3.05f, 0f, 3.45f, 9.3f)
                    out[2].set(3.05f, 0f, 3.45f, 9.3f)
                }
                TaskMark.INTERRUPTED -> {
                    out[0].set(0f, -2.8f, 3.25f, 5.55f)
                    out[2].set(0f, 5.35f, 3.55f)
                }
                TaskMark.COMPLETE -> {
                    out[0].set(-4.1f, 1.85f, 2.95f, 6.364f, -45f)
                    out[2].set(2.2f, .05f, 2.95f, 11.455f, 45f)
                }
                else -> error("Missing resting pose")
            }
            return
        }
        val a = 2 * PI * (age % state.periodMs) / state.periodMs
        for (i in -1..1) {
            val dot = out[i + 1]
            val p = a - i * 2 * PI / 3
            when (state) {
                TaskMark.PREPARING -> {
                    val breath = (1 - cos(a).toFloat()) / 2
                    dot.set(i * (6.35f - 1.55f * breath), i * .55f * sin(a).toFloat(),
                        3.45f + breath * if (i == 0) .95f else -.55f)
                }
                TaskMark.SYNC -> dot.set(i * 5.5f + 1.2f * sin(p).toFloat(), -1.45f * cos(p).toFloat(),
                    3.3f + .8f * cos(p).toFloat())
                TaskMark.TRANSCRIBING -> {
                    val beat = p + .43 * sin(p)
                    val lift = (1 + cos(beat).toFloat()) / 2
                    dot.set(i * 5.8f + .85f * sin(beat).toFloat(), 1.45f - 4.8f * lift, 3.45f + .5f * lift)
                }
                TaskMark.SUMMARY -> dot.set(-6.1f * sin(p).toFloat(), -3.45f * cos(p).toFloat(),
                    3.55f - .65f * cos(p).toFloat())
                else -> error("Missing active pose")
            }
        }
    }
}
