package dev.watchmemory.recording.infrastructure.samsung

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import dev.koememo.samsung.SamsungPerformance
import dev.watchmemory.recording.application.PerformanceProbe
import dev.watchmemory.recording.application.ProbeResult
import java.io.File
import org.json.JSONObject

internal class SamsungPerformanceProbe(private val context: Context) : PerformanceProbe {
    override val title = "探测三星性能 SDK"
    @Volatile override var result: ProbeResult? = null
        private set

    /** Called on a worker. Concurrent settings instances share one probe per process. */
    @Synchronized override fun run(): ProbeResult {
        result?.let { return it }
        val start = SystemClock.elapsedRealtime()
        val event = JSONObject().put("event", "samsung_performance_probe")
            .put("model", Build.MODEL).put("build", Build.DISPLAY).put("time_ms", System.currentTimeMillis())
        fun failed(error: Throwable): ProbeResult {
            event.put("status", "error").put("exception", error.javaClass.name)
            return ProbeResult.Failed(error.javaClass.simpleName)
        }
        val message = try {
            val (status, version) = SamsungPerformance.probe(context)
            event.put("status", status).put("sdk_version", version)
            when (status) {
                "initialized" -> ProbeResult.Ready(version)
                "returned_false" -> ProbeResult.Rejected
                else -> ProbeResult.Unavailable
            }
        } catch (error: Exception) {
            failed(error)
        } catch (error: LinkageError) {
            failed(error)
        }
        event.put("elapsed_ms", SystemClock.elapsedRealtime() - start)
        Log.i("KoeMemoSPerf", event.toString())
        try {
            val directory = File(context.filesDir, "diagnostics")
            directory.mkdirs()
            File(directory, "samsung-performance.jsonl").appendText(event.toString() + "\n")
        } catch (error: Exception) {
            Log.w("KoeMemoSPerf", "Could not persist probe result", error)
        }
        result = message
        return message
    }
}
