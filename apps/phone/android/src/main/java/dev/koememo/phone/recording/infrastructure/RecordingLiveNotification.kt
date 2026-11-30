package dev.koememo.phone.recording.infrastructure

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.lifecycle.Observer
import dev.koememo.phone.LibraryActivity
import dev.koememo.phone.PhoneRecordingService
import dev.koememo.phone.R
import dev.koememo.phone.TranscriptionActivity
import dev.koememo.phone.transcription.domain.CaptionStatus
import dev.koememo.phone.transcription.domain.LiveCaption
import dev.koememo.phone.transcription.infrastructure.LiveTranscription
import java.io.File

/** Owned by one microphone foreground service. All updates run on the main looper. */
internal class RecordingLiveNotification(private val context: Context, private val source: String,
                                         private val captionsEnabled: Boolean,
                                         private val captionInTitle: Boolean = usesColorOsCard()) {
    companion object {
        // ColorOS displays the promoted card title alongside the system timer, omitting both body fields.
        private fun usesColorOsCard() = Build.VERSION.SDK_INT >= 36 &&
            listOf("OnePlus", "OPPO", "realme").any { it.equals(Build.BRAND, ignoreCase = true) }

        const val ID = 3
        const val CHANNEL = "phone_microphone"
        const val LOCK_CAPTIONS = "lock_screen_captions"
        const val OPEN_LIVE = "dev.koememo.phone.OPEN_LIVE_CAPTIONS"
        const val DISMISS = "dev.koememo.phone.DISMISS_RECORDING_NOTIFICATION"
        // Public Notification.EXTRA_REQUEST_PROMOTED_ONGOING, available from API 36.
        const val PROMOTE = "android.requestPromotedOngoing"
    }

    private val manager = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences(PhoneCaptureService.STATE, Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private val stop = serviceIntent(PhoneCaptureService.STOP)
    private val dismiss = serviceIntent(DISMISS)
    private val open = PendingIntent.getActivity(context, 0, Intent(context, LibraryActivity::class.java)
        .setAction(if (captionsEnabled) OPEN_LIVE else Intent.ACTION_MAIN), flags)
    private var transcript: PendingIntent? = null
    private var since = 0L
    private var finishing = false
    private var hidden = false
    private var observed = false
    private var previewAllowed = false
    private var latest = LiveCaption()
    private var nextUpdate = 0L
    private val refresh = Runnable {
        if (!hidden && !finishing && since != 0L) {
            manager.notify(ID, build())
            nextUpdate = SystemClock.uptimeMillis() + 1000
        }
    }
    private val observer = Observer<LiveCaption> { value ->
        if (latest != value) {
            latest = value
            if (previewAllowed && !hidden && !finishing && since != 0L && !handler.hasCallbacks(refresh))
                handler.postAtTime(refresh, nextUpdate)
        }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updatePrivacy()
    }
    private val preference = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == LOCK_CAPTIONS) updatePrivacy()
    }
    private fun updatePrivacy() {
        previewAllowed = captionsEnabled && canShowCaptions()
        handler.removeCallbacks(refresh)
        refresh.run()
    }
    private fun serviceIntent(action: String) = PendingIntent.getService(context, 0,
        Intent(context, PhoneRecordingService::class.java).setAction(action), flags)

    fun preparing(): Notification {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.record_channel),
            NotificationManager.IMPORTANCE_LOW))
        return build()
    }

    fun started(session: File, firstAudio: Long) {
        if (finishing || hidden || since != 0L) return
        since = firstAudio
        if (captionsEnabled) {
            transcript = PendingIntent.getActivity(context, 1, Intent(context, TranscriptionActivity::class.java)
                .putExtra("path", session.path), flags)
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            context.registerReceiver(screen, filter)
            prefs.registerOnSharedPreferenceChangeListener(preference)
            observed = true
            LiveTranscription.display.observeForever(observer)
        }
        updatePrivacy()
    }

    private fun canShowCaptions() = prefs.getBoolean(LOCK_CAPTIONS, false) ||
        (context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)

    private fun addCaptionPreview(builder: Notification.Builder) {
        val last = latest.last?.takeIf { it.kind == "sentence" }?.text.orEmpty().trim().takeLast(240)
        val draft = latest.draft.trim().takeLast(240)
        val status = when {
            latest.notice == CaptionStatus.FAILED || latest.last?.kind == "error" -> R.string.live_failed
            last.isNotEmpty() || draft.isNotEmpty() -> null
            latest.last?.kind == "gap" -> R.string.live_gap
            latest.notice == CaptionStatus.LOADING -> R.string.live_loading
            latest.notice == CaptionStatus.EMPTY -> R.string.live_empty
            else -> R.string.live_listening
        }
        val line = status?.let(context::getString) ?: draft.ifEmpty { last }.lineSequence().joinToString(" ") { it.trim() }
        builder.setContentText(line)
        if (captionInTitle) builder.setContentTitle(line).setSubText(source)
        if (status != null) {
            builder.setStyle(Notification.BigTextStyle().bigText(line))
            return
        }
        val expanded = SpannableStringBuilder().apply {
            if (last.isNotEmpty() && last != draft) append(last)
            if (draft.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                val start = length
                append(draft)
                setSpan(StyleSpan(android.graphics.Typeface.BOLD), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        builder.setStyle(Notification.BigTextStyle().bigText(expanded))
    }

    internal fun build(): Notification {
        val active = since != 0L && !finishing
        val title = when {
            finishing -> R.string.notice_saving
            active -> R.string.record_notification
            else -> R.string.notice_connecting
        }
        val heading = if (active && captionsEnabled) context.getString(R.string.notice_recording_source, source)
            else context.getString(title)
        fun base() = Notification.Builder(context, CHANNEL)
            .setColor(context.getColor(R.color.koe_tertiary))
            .setSmallIcon(R.drawable.ic_mic).setContentTitle(heading).setContentText(source)
            .setOngoing(true).setLocalOnly(true).setOnlyAlertOnce(true).setContentIntent(open).setDeleteIntent(dismiss)
            .setShowWhen(active).setUsesChronometer(active).setWhen(since)
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                if (active && Build.VERSION.SDK_INT >= 36) addExtras(Bundle().apply { putBoolean(PROMOTE, true) })
                if (!finishing) addAction(Notification.Action.Builder(null, context.getString(R.string.stop_notification), stop).build())
            }
        val builder = base().setVisibility(Notification.VISIBILITY_PRIVATE)
        if (active && captionsEnabled) {
            if (previewAllowed && canShowCaptions()) addCaptionPreview(builder)
            transcript?.let {
                builder.addAction(Notification.Action.Builder(null, context.getString(R.string.notice_full_text), it).build())
            }
        }
        return builder.setPublicVersion(base().build()).build()
    }

    fun saving() {
        if (finishing) return
        finishing = true
        detach()
        if (!hidden) manager.notify(ID, build())
    }

    fun dismissed() { hidden = true; detach() }

    fun detach() {
        handler.removeCallbacks(refresh)
        if (observed) {
            LiveTranscription.display.removeObserver(observer)
            prefs.unregisterOnSharedPreferenceChangeListener(preference)
            context.unregisterReceiver(screen)
            observed = false
        }
    }
}
