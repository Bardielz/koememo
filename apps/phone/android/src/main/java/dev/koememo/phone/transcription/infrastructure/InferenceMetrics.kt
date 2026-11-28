package dev.koememo.phone.transcription.infrastructure

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Log
import dev.koememo.telemetry.DeviceTelemetry
import java.io.File
import org.json.JSONObject

/** Boundary snapshots for an offline job. Device battery and app-process CPU have different scopes. */
internal class InferenceMetrics(context: Context, private val model: String, private val attempt: String) {
    private val battery = DeviceTelemetry.android(context)
    private val directory = File(context.filesDir, "metrics")
    private val start = SystemClock.elapsedRealtime()

    fun record(event: String) {
        try {
            val line = JSONObject(battery.snapshot()).apply {
                put("event", event)
                put("model_backend", model)
                put("attempt", attempt)
                put("timestamp_ms", System.currentTimeMillis())
                put("elapsed_ms", SystemClock.elapsedRealtime() - start)
                put("app_process_cpu_ms", Process.getElapsedCpuTime())
            }.toString()
            check(directory.isDirectory || directory.mkdirs())
            val file = File(directory, "inference.jsonl")
            if (file.length() >= 1024 * 1024) {
                android.system.Os.rename(file.path, File(directory, "inference.previous.jsonl").path)
            }
            file.appendText(line + "\n")
            Log.i("KoeMemoInference", line)
        } catch (failure: Exception) {
            Log.w("KoeMemoInference", "Could not record task metrics", failure)
        }
    }
}
