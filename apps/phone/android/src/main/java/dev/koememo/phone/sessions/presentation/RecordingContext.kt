package dev.koememo.phone.sessions.presentation

import android.content.Context
import dev.koememo.phone.R
import dev.koememo.sync.ContextWindow
import java.text.NumberFormat

internal fun ContextWindow.description(context: Context): String = with(context) {
    val motion = meanMotion?.let { getString(R.string.health_motion, it) } ?: getString(R.string.health_no_motion)
    val format = NumberFormat.getNumberInstance(resources.configuration.locales[0]).apply { maximumFractionDigits = 1 }
    val heart = when {
        validHeartCount == 0 -> getString(if (heartCount == 0) R.string.health_local_absent else R.string.health_local_invalid)
        minBpm == maxBpm -> getString(R.string.health_watch_pulse, format.format(minBpm))
        else -> getString(R.string.health_watch_pulse_range, format.format(minBpm), format.format(maxBpm))
    }
    "$motion · $heart\n" + getString(R.string.health_coverage, validHeartCount, heartCount, seconds - heartSeconds, seconds)
}
