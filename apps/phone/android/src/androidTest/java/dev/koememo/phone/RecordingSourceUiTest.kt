package dev.koememo.phone

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import dev.koememo.phone.recording.infrastructure.PhoneCaptureService
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordingSourceUiTest {
    private fun button(view: View, match: (MaterialButton) -> Boolean): MaterialButton? {
        if (view is MaterialButton && match(view)) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            button(view.getChildAt(i), match)?.let { return it }
        }
        return null
    }
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(75)
        assertTrue(condition())
    }

    @Test fun standaloneRecordStartsInOneTapAndClockSurvivesReopening() {
        assumeTrue(android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.MODEL.contains("sdk", true))
        val inst = InstrumentationRegistry.getInstrumentation()
        val app = inst.targetContext
        inst.uiAutomation.grantRuntimePermission(app.packageName, android.Manifest.permission.RECORD_AUDIO)
        check(!PhoneCaptureService.running)
        ActivityScenario.launch(LibraryActivity::class.java).use { screen ->
            try {
                screen.onActivity { activity ->
                    checkNotNull(button(activity.window.decorView) { it.text == activity.getString(R.string.record_phone) }).performClick()
                }
                await { PhoneCaptureService.running && PhoneCaptureService.firstFrameElapsed > 0 }
                val first = PhoneCaptureService.firstFrameElapsed
                screen.moveToState(Lifecycle.State.CREATED)
                SystemClock.sleep(2300)
                screen.moveToState(Lifecycle.State.RESUMED)
                screen.recreate()
                screen.onActivity { activity ->
                    val stop = checkNotNull(button(activity.window.decorView) {
                        it.contentDescription?.startsWith(activity.getString(R.string.stop_notification)) == true
                    })
                    assertTrue(stop.text.matches(Regex("[0-9]+:[0-5][0-9]")))
                    assertNotEquals("00:00", stop.text.toString())
                    assertEquals(first, PhoneCaptureService.firstFrameElapsed)
                    stop.performClick()
                }
                await { !PhoneCaptureService.running }
                val prefs = app.getSharedPreferences(PhoneCaptureService.STATE, 0)
                assertEquals("saved", prefs.getString("state", null))
                val session = checkNotNull(prefs.getString(PhoneCaptureService.PLAYABLE_SESSION, null))
                val clip = java.io.File(app.filesDir, "audio/${dev.koememo.phone.sessions.domain.PHONE_SOURCE}/$session")
                    .listFiles()!!.first { it.extension == "aac" }
                val player = android.media.MediaPlayer()
                try {
                    player.setDataSource(clip.absolutePath)
                    player.prepare()
                    assertTrue(player.duration > 1000)
                } finally { player.release() }
            } finally {
                if (PhoneCaptureService.running) {
                    app.startService(android.content.Intent(app, PhoneRecordingService::class.java).setAction(PhoneCaptureService.STOP))
                    await { !PhoneCaptureService.running }
                }
            }
        }
    }
}
