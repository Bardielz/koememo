package dev.koememo.phone

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.recording.infrastructure.PhoneCaptureService
import dev.koememo.phone.recording.infrastructure.RecordingLiveNotification
import dev.koememo.phone.transcription.domain.CaptionStatus
import dev.koememo.phone.transcription.domain.LiveCaption
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.phone.transcription.infrastructure.LiveTranscription
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test

class RecordingLiveNotificationTest {
    @Test fun captionsUpdateOneNotificationAndStopPreventsLateUpdates() = verifyCaptionUpdates(false)
    @Test fun promotedColorOsTitleShowsCaptionsOnlyInThePrivateVersion() = verifyCaptionUpdates(true)

    private fun verifyCaptionUpdates(captionInTitle: Boolean) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val manager = ctx.getSystemService(NotificationManager::class.java)
        assumeFalse(PhoneCaptureService.running || manager.activeNotifications.any { it.id == RecordingLiveNotification.ID })
        val prefs = ctx.getSharedPreferences(PhoneCaptureService.STATE, Context.MODE_PRIVATE)
        val previous = prefs.all[RecordingLiveNotification.LOCK_CAPTIONS] as? Boolean
        val notice = RecordingLiveNotification(ctx, "Test mic", true, captionInTitle)
        fun current() = manager.activeNotifications.singleOrNull { it.id == RecordingLiveNotification.ID }?.notification
        fun await(check: (Notification) -> Boolean): Notification {
            val end = SystemClock.elapsedRealtime() + 5000
            do {
                current()?.let { if (check(it)) return it }
                SystemClock.sleep(50)
            } while (SystemClock.elapsedRealtime() < end)
            error("Notification update timed out")
        }
        val since = System.currentTimeMillis() - 3000
        val sentence = LiveLine("sentence", 0, 16000, "First sentence.")
        try {
            inst.runOnMainSync {
                prefs.edit().putBoolean(RecordingLiveNotification.LOCK_CAPTIONS, true).apply()
                assertFalse(notice.preparing().extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
                LiveTranscription.display.value = LiveCaption(listOf(sentence), "Draft")
                notice.started(ctx.cacheDir, since)
            }
            val posted = await { it.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() == "First sentence.\nDraft" }
            assertEquals(Build.VERSION.SDK_INT >= 36, posted.extras.getBoolean(RecordingLiveNotification.PROMOTE))
            val sourceHeading = ctx.getString(R.string.notice_recording_source, "Test mic")
            assertEquals(if (captionInTitle) "Draft" else sourceHeading, posted.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertEquals(sourceHeading, posted.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertEquals("Draft", posted.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertEquals("Test mic", posted.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertEquals(since, posted.`when`)
            assertTrue(posted.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            assertNull(posted.publicVersion.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
            assertEquals(2, posted.actions.size)
            android.util.Log.i("KoeMemoNoticeTest", "sdk=${Build.VERSION.SDK_INT} flags=${posted.flags}")
            inst.runOnMainSync { LiveTranscription.display.value = LiveCaption(listOf(sentence), "Updated draft") }
            val updated = await { it.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() == "First sentence.\nUpdated draft" }
            assertEquals(if (captionInTitle) "Updated draft" else sourceHeading, updated.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertEquals("Updated draft", updated.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            val final = LiveLine("sentence", 16000, 32000, "Second sentence.")
            inst.runOnMainSync { LiveTranscription.display.value = LiveCaption(listOf(sentence, final)) }
            val committed = await { it.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() == final.text }
            assertEquals(if (captionInTitle) final.text else sourceHeading, committed.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertEquals(final.text, committed.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
            val gap = LiveLine("gap", 32000, 48000, "")
            inst.runOnMainSync { LiveTranscription.display.value = LiveCaption(listOf(final, gap)) }
            val missed = ctx.getString(R.string.live_gap)
            val gapNotice = await { it.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() == missed }
            assertEquals(missed, gapNotice.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
            if (captionInTitle) assertEquals(missed, gapNotice.extras.getCharSequence(Notification.EXTRA_TITLE))
            inst.runOnMainSync { LiveTranscription.display.value = LiveCaption(listOf(final, gap), "New words") }
            await { it.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() == "New words" }
            inst.runOnMainSync { LiveTranscription.display.value = LiveCaption(notice = CaptionStatus.EMPTY) }
            await { it.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() == ctx.getString(R.string.live_empty) }
            inst.runOnMainSync {
                notice.saving()
                LiveTranscription.display.value = LiveCaption(listOf(sentence), "Late result")
            }
            val saved = await { !it.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) }
            assertEquals("Test mic", saved.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertNull(saved.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
            assertFalse(saved.extras.getBoolean(RecordingLiveNotification.PROMOTE))
            assertTrue(saved.actions.isNullOrEmpty())
        } finally {
            inst.runOnMainSync {
                notice.detach()
                manager.cancel(RecordingLiveNotification.ID)
                prefs.edit().apply {
                    if (previous == null) remove(RecordingLiveNotification.LOCK_CAPTIONS)
                    else putBoolean(RecordingLiveNotification.LOCK_CAPTIONS, previous)
                }.apply()
            }
        }
    }
}
