package dev.koememo.phone.sync.infrastructure

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import dev.koememo.phone.R

internal fun watchSyncNotification(context: Context, message: String, checked: Int, total: Int,
                                   open: PendingIntent, pause: PendingIntent?): Notification {
    return Notification.Builder(context, "transfer")
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(context.getString(R.string.sync_notification_title))
        .setContentText(message)
        .setSubText(context.getString(R.string.sync_all_dates_notice))
        .setProgress(total, if (total > 0) checked else 0, total == 0)
        .setCategory(Notification.CATEGORY_PROGRESS).setShowWhen(false)
        .setLocalOnly(true).setOnlyAlertOnce(true).setOngoing(true)
        .setContentIntent(open)
        .apply { if (pause != null) addAction(Notification.Action.Builder(null, context.getString(R.string.sync_pause), pause).build()) }
        .build()
}
