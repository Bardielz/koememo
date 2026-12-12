package dev.koememo.phone.recording.infrastructure

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import dev.koememo.phone.sessions.domain.PHONE_SOURCE
import dev.koememo.phone.R
import dev.koememo.phone.settings.infrastructure.PhoneExperiments
import dev.koememo.phone.transcription.domain.LiveCaption
import dev.koememo.phone.transcription.infrastructure.LiveAsrEngine
import dev.koememo.phone.transcription.infrastructure.LiveModel
import dev.koememo.phone.transcription.infrastructure.LiveTranscription
import dev.koememo.phone.transcription.infrastructure.offline.defaultAsr
import dev.koememo.sync.TimelineJournal
import dev.watchmemory.recording.application.*
import dev.watchmemory.recording.domain.*
import dev.watchmemory.recording.infrastructure.android.AndroidDiagnosticClock
import dev.watchmemory.recording.infrastructure.android.AndroidDiagnosticTrace
import dev.watchmemory.recording.infrastructure.audio.*
import dev.watchmemory.recording.infrastructure.storage.SegmentWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import org.json.JSONObject

abstract class PhoneCaptureService : Service() {
    companion object {
        const val START = "dev.koememo.phone.START_MICROPHONE"
        const val STOP = "dev.koememo.phone.STOP_MICROPHONE"
        const val STATE = "phone_capture_state"
        const val STOPPING = "stopping"
        const val FINISHING_CAPTIONS = "finishing_captions"
        const val PLAYABLE_SESSION = "playable_session"
        @Volatile var firstFrameElapsed = 0L
            private set
        @Volatile var running = false
            private set
    }
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences(STATE, MODE_PRIVATE) }
    @Volatile private var stopping = false
    private var notice: RecordingLiveNotification? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == RecordingLiveNotification.DISMISS) {
            notice?.dismissed()
            if (!running) stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == STOP && running && !stopping) {
            prefs.edit().putString("state", STOPPING).apply()
            stopping = true
            notice?.saving()
        }
        if (running) return START_NOT_STICKY
        if (intent?.action != START || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(AudioManager::class.java)
        val input = PhoneMicrophone.available(manager).firstOrNull {
            it.id == intent.getIntExtra("input", -1) && it.communication == intent.getBooleanExtra("communication", false)
        }
        if (input == null) {
            prefs.edit().putString("state", "missing").apply()
            stopSelf()
            return START_NOT_STICKY
        }
        val transcribe = prefs.getBoolean(LiveModel.ENABLED, false) && LiveAsrEngine.installed(this)
        val notification = RecordingLiveNotification(this, input.label(this), transcribe)
        notice = notification
        startForeground(RecordingLiveNotification.ID, notification.preparing(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        stopping = false
        firstFrameElapsed = 0L
        running = true
        LiveTranscription.display.value = LiveCaption()
        prefs.edit().putBoolean("active", true).putString("state", "recording").putString("headset", input.headset)
            .remove("status").remove(PLAYABLE_SESSION).apply()
        Thread({
            var captions: LiveTranscription? = null
            var captured: File? = null
            val error = try {
                withPhoneInput(manager, input, { stopping }) { device ->
                    val source = if (PhoneMicrophone.bluetooth(device.type)) MediaRecorder.AudioSource.VOICE_COMMUNICATION
                        else MediaRecorder.AudioSource.MIC
                    capture(input, device, source) { dir ->
                        captured = dir
                        if (transcribe) LiveTranscription(applicationContext, dir) { caption ->
                            main.post {
                                if (notice === notification && !stopping) LiveTranscription.display.value = caption
                            }
                        }.also { captions = it } else null
                    }
                }
                null
            } catch (e: Exception) { e.localizedMessage ?: getString(R.string.record_error) }
            captions?.finishInput()
            main.post {
                notice?.detach()
                notice = null
                running = false
                prefs.edit().putBoolean("active", false).putString("state", if (error == null) "saved" else "error")
                    .putString("detail", error).apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            // No service or microphone state below this point. A new recording may already be running.
            captions?.close()
            if (captions != null && error == null) captured?.let { dir ->
                dev.koememo.phone.transcription.infrastructure.lab.RecordingOverviewWorker.enqueue(
                    applicationContext, dir, applicationContext.defaultAsr())
            }
        }, "KoeMemoPhoneMic").start()
        return START_NOT_STICKY
    }

    private fun capture(input: PhoneMicrophone, device: android.media.AudioDeviceInfo, source: Int,
                        openCaptions: (File) -> LiveTranscription?) {
        val wall = System.currentTimeMillis()
        val boot = SystemClock.elapsedRealtime()
        val run = UUID.randomUUID().toString().take(8)
        val id = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(wall)) + "-" + run
        val dir = File(filesDir, "audio/$PHONE_SOURCE/$id")
        val staging = File(filesDir, "phone-capture-pending/$id")
        check(dir.mkdirs() && staging.mkdirs()) { getString(R.string.record_no_dir) }
        fun checkSpace() = check(dir.usableSpace >= RecordingSafety.MIN_FREE_BYTES) { getString(R.string.record_no_space) }
        checkSpace()
        val journal = File(dir, TimelineJournal.FILE)
        fun event(type: String, fields: Map<String, Any>) {
            java.io.FileOutputStream(journal, true).use {
                it.write((JSONObject(fields).put("event", type).toString() + "\n").toByteArray())
                if (type == "run_started" || type == "segment_closed") it.fd.sync()
            }
        }
        val describeBackend = PhoneExperiments.enabled(this)
        val observer = object : CaptureObserver {
            override fun configured(fields: Map<String, Any>) {
                if ("audio_boottime_ns" in fields || "capture_end_samples" in fields) event("audio_configuration", fields)
                else if (describeBackend && ("encoder" in fields || "ns_status" in fields)) event("capture_backend", fields)
            }
            override fun level(db: Double) {}
            private var announced = false
            override fun frames(count: Int) {
                if (!announced && count > 0) {
                    announced = true
                    val firstAudio = System.currentTimeMillis()
                    firstFrameElapsed = SystemClock.elapsedRealtime()
                    main.post {
                        if (!stopping) {
                            prefs.edit().putLong("first_frame_elapsed", firstFrameElapsed).apply()
                            notice?.started(dir, firstAudio)
                        }
                    }
                }
            }
            override fun silenced(value: Boolean) { check(!value) { getString(R.string.record_muted) } }
        }
        val config = RecordingConfiguration(RecordingSource.MIC, 16000, RecordingEncoding.AAC, 48000, false)
        val request = CaptureRequest(config, observer, RecordingDiagnostics(false, AndroidDiagnosticClock, AndroidDiagnosticTrace),
            ::checkSpace, { stopping })
        var closed = 0
        val live = openCaptions(dir)
        try {
            val backend = AndroidCaptureBackend(useNegotiatedInput = true, openInput = { kind, _ ->
                val mic = openPhoneMicrophone(device, kind, source)
                try {
                    event("run_started", mapOf("run" to run, "sample_rate" to mic.sampleRate, "channels" to mic.channels, "wall_ms" to wall,
                        "elapsed_ms" to boot, "input_type" to if (input.headset == null) "builtin" else "bluetooth",
                        "input_device" to input.headset.orEmpty()))
                    live?.tap(mic) ?: mic
                } catch (error: Throwable) {
                    mic.release()
                    throw error
                }
            })
            SegmentWriter(staging, "run-$run") { segment ->
                val target = File(dir, segment.name)
                check(File(staging, segment.name).renameTo(target)) { getString(R.string.record_write_error) }
                event("segment_closed", mapOf("run" to run, "file" to segment.name, "sha256" to segment.sha256,
                    "playback_start_us" to segment.playbackStartUs, "end_pts_us" to segment.endPtsUs))
                closed++
                if (closed == 1) prefs.edit().putString(PLAYABLE_SESSION, id).apply()
            }.use { backend.record(request, it) }
            check(closed > 0) { getString(R.string.record_short) }
            event("run_stopped", mapOf("wall_ms" to System.currentTimeMillis()))
        } catch (e: Exception) {
            event("error", mapOf("wall_ms" to System.currentTimeMillis()))
            throw e
        } finally {
            main.post { notice?.saving() }
            staging.delete() // Only remove an empty staging directory.
        }
    }
    override fun onDestroy() { stopping = true; notice?.detach(); notice = null; super.onDestroy() }
}
