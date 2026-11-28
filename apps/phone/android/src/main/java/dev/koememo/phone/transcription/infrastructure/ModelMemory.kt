package dev.koememo.phone.transcription.infrastructure

import android.app.ActivityManager
import android.content.Context
import dev.koememo.phone.R

internal class InsufficientModelMemory(message: String) : IllegalStateException(message)

/** Reserve Android's own low-memory threshold before starting a CPU worker with resident weights. */
internal fun requireWeightMemory(context: Context, model: String, weightBytes: Long) {
    val info = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
    if (info.lowMemory || weightBytes > (info.availMem - info.threshold).coerceAtLeast(0L)) {
        throw InsufficientModelMemory(context.getString(R.string.model_memory_low, model))
    }
}
