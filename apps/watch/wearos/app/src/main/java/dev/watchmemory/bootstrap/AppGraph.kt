package dev.watchmemory.bootstrap

import dev.watchmemory.recording.infrastructure.audio.captureDevice
import dev.watchmemory.recording.infrastructure.audio.supportsUnprocessed
import io.github.bardielz.fieldsignalkit.android.sensors.WearPlatform
import io.github.bardielz.fieldsignalkit.android.voice.VoiceProbability
import dev.koememo.samsung.performanceProbes
import android.content.Context
import dev.watchmemory.recording.application.*
import dev.watchmemory.recording.infrastructure.settings.SharedPreferencesSettings
import dev.watchmemory.recording.infrastructure.storage.FileRecordingRepository
import java.util.UUID
import dev.watchmemory.recording.infrastructure.storage.RecordingWriterFactory
import dev.watchmemory.recording.infrastructure.android.IntentRecordingControls
import dev.watchmemory.recording.infrastructure.audio.AndroidRecordingPlayback

/** Explicit composition root; Android dependencies never enter domain/application modules. */
class AppGraph private constructor(context: Context) {
    private val platform = WearPlatform(context)
    val performanceProbes = performanceProbes(context, "探测三星性能 SDK") { report ->
        android.util.Log.i("KoeMemoSPerf", report)
        val directory = java.io.File(context.filesDir, "diagnostics")
        directory.mkdirs()
        java.io.File(directory, "samsung-performance.jsonl").appendText(report + "\n")
    }
    val wearSignals by lazy { platform.signals("标准", "三星") }
    private val exitEvidence = dev.koememo.telemetry.ProcessExitEvidence(context)
    fun processExitEvidence() = exitEvidence.snapshot()
    val captureBackends = CaptureBackends(
        captureDevice(),
        listOf(dev.watchmemory.recording.infrastructure.audio.AndroidCaptureBackend(openVoice = { rate ->
            VoiceProbability.open(context.assets, rate, "silero/vad-v5.1.onnx")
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
        supportsUnprocessed(context))
    companion object {
        @Volatile private var instance: AppGraph? = null
        fun get(context: Context): AppGraph = instance ?: synchronized(this) {
            instance ?: AppGraph(context.applicationContext).also { instance = it }
        }
    }
}
