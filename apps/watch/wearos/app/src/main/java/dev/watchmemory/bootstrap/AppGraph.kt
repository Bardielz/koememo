package dev.watchmemory.bootstrap

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.AudioManager
import dev.watchmemory.recording.application.*
import dev.watchmemory.recording.infrastructure.settings.SharedPreferencesSettings
import dev.watchmemory.recording.infrastructure.storage.FileRecordingRepository
import java.util.UUID
import dev.watchmemory.recording.infrastructure.storage.RecordingWriterFactory
import dev.watchmemory.recording.infrastructure.android.IntentRecordingControls
import dev.watchmemory.recording.infrastructure.audio.AndroidRecordingPlayback
import dev.watchmemory.recording.infrastructure.android.AndroidWearSignal
import dev.watchmemory.recording.infrastructure.samsung.SamsungPerformanceProbe
import dev.watchmemory.recording.infrastructure.samsung.samsungOffBodySignal

/** Explicit composition root; Android dependencies never enter domain/application modules. */
class AppGraph private constructor(context: Context) {
    private val samsung = android.os.Build.MANUFACTURER.equals("samsung", ignoreCase = true)
    val performanceProbes: List<PerformanceProbe> =
        if (samsung) listOf(SamsungPerformanceProbe(context)) else emptyList()
    val wearSignals: List<WearSignalSource> by lazy {
        val manager = context.getSystemService(SensorManager::class.java)
        buildList {
            add(AndroidWearSignal(manager, Sensor.STRING_TYPE_LOW_LATENCY_OFFBODY_DETECT, "标准", reportsOffOn = true))
            if (samsung) add(samsungOffBodySignal(manager))
        }
    }
    private val exitEvidence = dev.watchmemory.recording.infrastructure.android.ProcessExitEvidence(context)
    fun processExitEvidence() = exitEvidence.snapshot()
    val captureBackends = CaptureBackends(
        WatchDevice(android.os.Build.MANUFACTURER, android.os.Build.MODEL, android.os.Build.VERSION.SDK_INT),
        listOf(dev.watchmemory.recording.infrastructure.audio.AndroidCaptureBackend(openVoice = { rate ->
            dev.watchmemory.recording.infrastructure.audio.VoiceProbability.open(context.assets, rate)
        }))
    )
    val telemetry = dev.koememo.telemetry.DeviceTelemetry.android(context)
    val runtime = RecordingRuntime()
    val state: RecordingReadModel get() = runtime
    val repository = FileRecordingRepository(context)
    val writerFactory = RecordingWriterFactory(repository)
    val controls: RecordingControls = IntentRecordingControls(context)
    val playback: RecordingPlayback = AndroidRecordingPlayback()
    val sessions = RecordingSessions(repository) { "run-" + UUID.randomUUID().toString().take(8) }
    val settings = RecordingSettings(SharedPreferencesSettings(context), state,
        context.getSystemService(AudioManager::class.java).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true")
    companion object {
        @Volatile private var instance: AppGraph? = null
        fun get(context: Context): AppGraph = instance ?: synchronized(this) {
            instance ?: AppGraph(context.applicationContext).also { instance = it }
        }
    }
}
