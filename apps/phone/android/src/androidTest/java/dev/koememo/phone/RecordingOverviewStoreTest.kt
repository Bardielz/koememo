package dev.koememo.phone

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
