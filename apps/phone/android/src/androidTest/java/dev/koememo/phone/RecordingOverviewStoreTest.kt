package dev.koememo.phone

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.sessions.infrastructure.SavedOverview
import dev.koememo.phone.transcription.domain.RecordingOverview
import dev.koememo.phone.sessions.presentation.sessionRow
import java.io.File
import java.util.Locale
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class RecordingOverviewStoreTest {
    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }

    @Test fun aNewOverviewAppearsAboveDetailsInTheSameScrollingPage() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val dir = File(ctx.filesDir, "audio/test-overview/" + UUID.randomUUID())
        assertTrue(dir.mkdirs())
        val names = RecordingNames(ctx)
        val value = RecordingOverview("东岸散步", listOf("旧车站"), "周六约在旧车站见面，再沿东岸散步。")
        val intent = Intent(ctx, LibraryActivity::class.java).putExtra("segments", dir.path)
        try {
            ActivityScenario.launch<LibraryActivity>(intent).use { screen ->
                screen.onActivity { activity ->
                    val root = activity.findViewById<ViewGroup>(android.R.id.content)
                    val headings = root.descendants().filterIsInstance<TextView>()
                    assertFalse(headings.any { it.text == ctx.getString(R.string.overview_heading) && it.isShown })
                }
                names.saveOverview(dir, null, SavedOverview(value, false, "test"))
                instrumentation.waitForIdleSync()
                screen.onActivity { activity ->
                    val root = activity.findViewById<ViewGroup>(android.R.id.content)
                    val scroll = root.descendants().filterIsInstance<ScrollView>().single()
                    val text = scroll.descendants().filterIsInstance<TextView>()
                        .filter { it.isShown }.map { it.text.toString() }.toList()
                    val heading = text.indexOf(ctx.getString(R.string.overview_heading))
                    val summary = text.indexOf(value.summary)
                    val source = text.indexOfFirst { it.contains(ctx.getString(R.string.overview_from_transcript)) && it.contains("旧车站") }
                    val details = text.indexOf(ctx.getString(R.string.overview_recording_details))
                    assertTrue(heading >= 0 && summary > heading && source > summary && details > source)
                    assertTrue(text.indexOf(ctx.getString(R.string.transcript)) > details)
                }
            }
        } finally {
            names.overviews.edit().remove("test-overview/${dir.name}").commit()
            dir.deleteRecursively()
        }
    }

    @Test fun aGeneratedTitleIsSearchableWithoutOverwritingManualOrOtherRunNames() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.filesDir, "audio/test-overview/" + UUID.randomUUID())
        val names = RecordingNames(ctx)
        val value = RecordingOverview("去东岸", listOf("旧车站", "周六"), "约好周六在旧车站见面。")
        names.save(dir, "手工标题", "morning")
        try {
            names.saveOverview(dir, "morning", SavedOverview(value, false, "test"))
            assertEquals("手工标题", names.get(dir, "morning"))
            assertNull(names.get(dir, "evening"))
            assertNull(names.get(dir))
            val stored = requireNotNull(names.overview(dir, "morning"))
            assertTrue(sessionRow(dir, "", Locale.CHINA, names.get(dir, "morning"), keywords = stored.value.keywords).matches("旧车站"))
            names.save(dir, "", "morning")
            assertEquals("去东岸", names.get(dir, "morning"))
        } finally {
            names.save(dir, "", "morning")
            names.overviews.edit().remove("test-overview/${dir.name}#morning").commit()
        }
    }
}
