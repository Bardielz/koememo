package dev.koememo.phone.sessions.presentation

import android.content.Context
import android.content.pm.PackageManager
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.sessions.domain.*
import dev.koememo.phone.sessions.infrastructure.recordingHealthSource
import dev.koememo.phone.sessions.infrastructure.healthPermissions
import dev.koememo.phone.transcription.domain.CaptionAudio
import kotlinx.coroutines.*

/** Foreground-only context. The panel retains health readings only while its reader is open. */
internal class RecordingHealthPanel(private val screen: AppCompatActivity, private val changed: () -> Unit) {
    private val prefs = screen.getSharedPreferences("health_context", Context.MODE_PRIVATE)
    private val source = recordingHealthSource(screen)
    private val permissions = healthPermissions.values
    private val request = screen.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { reload() }
    private val enabled get() = prefs.getBoolean("enabled", false)
    private val supported get() = source != null
    private fun grants() = permissions.filterTo(mutableSetOf()) { screen.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    val view = TextView(screen).apply {
        visibility = View.GONE
        setPaddingRelative(dp(16), dp(4), dp(16), dp(6))
        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
        setOnClickListener { configure() }
    }
    private var period: HealthInterval? = null
    private var foreground = false
    private var bound = false
    private var job: Job? = null
    private var health: RecordingHealth? = null
    private var local = ""
    private var system = ""

    fun bind(interval: HealthInterval?, localSummary: String) {
        val first = !bound
        bound = true
        local = localSummary
        if (first || period != interval) { period = interval; reload() } else render()
    }
    fun start() { foreground = true; reload() }
    fun stop() { foreground = false; reload() }

    private fun render() {
        view.text = listOf(local, system).filter { it.isNotEmpty() }.joinToString("\n")
        view.visibility = if (view.text.isEmpty()) View.GONE else View.VISIBLE
    }

    fun configure() {
        val dialog = MaterialAlertDialogBuilder(screen).setTitle(R.string.health_title)
            .setMessage(if (supported) R.string.health_explanation else R.string.health_unavailable)
            .setNegativeButton(android.R.string.cancel, null)
        if (supported) {
            if (enabled) {
                dialog.setNeutralButton(R.string.health_disable) { _, _ ->
                    prefs.edit().putBoolean("enabled", false).apply()
                    reload()
                }
                dialog.setPositiveButton(R.string.health_refresh) { _, _ -> reload() }
                if (grants().size < permissions.size) {
                    dialog.setNegativeButton(R.string.health_enable) { _, _ -> requestAccess() }
                }
            } else dialog.setPositiveButton(R.string.health_enable) { _, _ -> requestAccess() }
        }
        dialog.show()
    }

    private fun requestAccess() {
        prefs.edit().putBoolean("enabled", true).apply()
        val missing = permissions.filterNot { it in grants() }
        if (missing.isNotEmpty()) request.launch(missing.toTypedArray()) else reload()
    }

    private fun reload() {
        job?.cancel()
        health = null
        system = ""
        changed()
        val range = period
        if (!foreground || !enabled || !bound) { render(); return }
        val allowed = grants()
        system = when {
            !supported -> screen.getString(R.string.health_unavailable)
            allowed.isEmpty() -> screen.getString(R.string.health_no_permissions)
            range == null -> screen.getString(R.string.health_no_clock)
            else -> screen.getString(R.string.health_loading)
        }
        render()
        if (source == null || allowed.isEmpty() || range == null) return
        job = screen.lifecycleScope.launch {
            system = try {
                val data = withContext(Dispatchers.IO) { source.read(range, healthPermissions.filterValues(allowed::contains).keys) }
                health = data
                val parts = data.workouts.map { (kind, ms) ->
                    val label = when (kind) {
                        WorkoutKind.WALK -> R.string.health_walk
                        WorkoutKind.RUN -> R.string.health_run
                        WorkoutKind.CYCLE -> R.string.health_cycle
                        WorkoutKind.SWIM -> R.string.health_swim
                        WorkoutKind.OTHER -> R.string.health_workout
                    }
                    screen.getString(R.string.health_overlap, screen.getString(label), android.text.format.DateUtils.formatElapsedTime(ms / 1000))
                }.toMutableList()
                data.steps?.let { parts += screen.getString(R.string.health_steps, it) }
                pulseLabel(data.pulse)?.let(parts::add)
                if (parts.isEmpty()) parts += screen.getString(R.string.health_empty)
                if (allowed.size < permissions.size) parts += screen.getString(R.string.health_partial)
                "Health Connect · " + parts.joinToString(" · ")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.getString(R.string.health_error) }
            render()
            changed()
        }
    }

    fun pulseFor(clips: List<CaptionAudio>): String? {
        val data = health ?: return null
        val samples = clips.flatMap { part ->
            data.samplesForAudio(part.clip, part.fromUs / 1000, (part.untilUs + 999) / 1000)
        }
        return pulseLabel(samples)?.let { "Health Connect · $it" }
    }

    private fun pulseLabel(samples: List<Pulse>): String? {
        if (samples.isEmpty()) return null
        val low = samples.minOf { it.bpm }
        val high = samples.maxOf { it.bpm }
        return if (low == high) screen.getString(R.string.health_pulse, low)
            else screen.getString(R.string.health_pulse_range, low, high)
    }
}
