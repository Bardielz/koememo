package dev.koememo.phone

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sync.infrastructure.watchSyncNotification
import org.junit.Assert.*
import org.junit.Test

class WatchSyncNotificationTest {
    @Test fun onlyKnownCatalogWorkShowsMeasuredProgress() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val open = PendingIntent.getActivity(context, 121, Intent(context, LibraryActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val pause = PendingIntent.getService(context, 122, Intent(context, SyncService::class.java), PendingIntent.FLAG_IMMUTABLE)
        val checking = watchSyncNotification(context, "catalog item 3/8", checked = 2, total = 8, open = open, pause = pause)
        assertEquals(Notification.CATEGORY_PROGRESS, checking.category)
        assertEquals(2, checking.extras.getInt(Notification.EXTRA_PROGRESS))
        assertEquals(8, checking.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertFalse(checking.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        assertEquals(context.getString(R.string.sync_all_dates_notice), checking.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
        assertEquals(context.getString(R.string.sync_pause), checking.actions.single().title)
        assertEquals(pause, checking.actions.single().actionIntent)
        assertEquals(open, checking.contentIntent)
        assertTrue(checking.flags and Notification.FLAG_LOCAL_ONLY != 0)
        val retry = watchSyncNotification(context, "reconnecting", checked = 2, total = 0, open = open, pause = pause)
        assertTrue(retry.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        assertEquals(0, retry.extras.getInt(Notification.EXTRA_PROGRESS))
    }
}
