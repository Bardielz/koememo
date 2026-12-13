package dev.koememo.phone.transcription.infrastructure

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import java.io.Closeable
import java.io.File

/** One idle heavyweight process across speech, review, summaries and retrieval. */
internal object LargeModels : ComponentCallbacks2 {
    val pool = WarmModel<Closeable>(15_000)
    private var registered = false
    @Synchronized fun register(context: Context) {
        if (!registered) {
            context.applicationContext.registerComponentCallbacks(this)
            registered = true
        }
    }
    override fun onTrimMemory(level: Int) = pool.trim()
    override fun onLowMemory() = pool.trim()
    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    fun stamp(file: File): String {
        val stat = android.system.Os.stat(file.path)
        return listOf(stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtime, stat.st_ctime).joinToString("/")
    }
}
