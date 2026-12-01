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

    @Test fun liveSummaryUpdatesAboveThePlayerAndOpeningTheManuscriptPreservesLibrarySearch() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val parent = File(ctx.filesDir, "audio/" + dev.koememo.phone.sessions.domain.PHONE_SOURCE).apply { mkdirs() }
        val dir = java.nio.file.Files.createTempDirectory(parent.toPath(), "reader").toFile()
        val names = RecordingNames(ctx)
        val title = "Reader-" + dir.name
        val value = RecordingOverview("东岸散步", listOf("旧车站"), "周六约在旧车站见面，再沿东岸散步。")
        val monitor = inst.addMonitor(TranscriptionActivity::class.java.name, null, false)
        var reader: android.app.Activity? = null
        try {
            names.save(dir, title)
            File(dir, "fixture.aac").writeText("test audio")
            val journal = dev.koememo.phone.transcription.infrastructure.CaptionJournal(dir)
            repeat(48) { index ->
                journal.append(dev.koememo.phone.transcription.domain.LiveLine("sentence", index * 16000L,
                    (index + 1) * 16000L, "Saved sentence $index."))
            }
            ActivityScenario.launch(LibraryActivity::class.java).use { library ->
                library.onActivity { screen ->
                    val views = screen.window.decorView.descendants()
                    val menu = views.filterIsInstance<com.google.android.material.appbar.MaterialToolbar>().single().menu
                    (0 until menu.size()).map(menu::getItem).single { it.title == ctx.getString(R.string.find_session) }.expandActionView()
                    views.filterIsInstance<android.widget.SearchView>().single().setQuery(title, false)
                }
                var tapped = false
                val until = android.os.SystemClock.elapsedRealtime() + 8_000
                while (!tapped && android.os.SystemClock.elapsedRealtime() < until) {
                    library.onActivity { screen ->
                        val entry = screen.window.decorView.descendants().firstOrNull {
                            it.isShown && it.isClickable && it.contentDescription?.contains(title) == true
                        }
                        tapped = entry?.performClick() == true
                    }
                    if (!tapped) android.os.SystemClock.sleep(50)
                }
                assertTrue("library row opens the reader", tapped)
                val screen = requireNotNull(inst.waitForMonitorWithTimeout(monitor, 5000))
                reader = screen
                val root = screen.window.decorView
                lateinit var list: android.widget.ListView
                lateinit var player: dev.koememo.phone.playback.presentation.RecordingPlayer
                fun await(condition: () -> Boolean) {
                    val deadline = android.os.SystemClock.elapsedRealtime() + 8000
                    do {
                        var done = false
                        inst.runOnMainSync { done = condition() }
                        if (done) return
                        android.os.SystemClock.sleep(50)
                    } while (android.os.SystemClock.elapsedRealtime() < deadline)
                    fail("Reader did not reach the expected state")
                }
                fun preview() = root.descendants().filterIsInstance<TextView>()
                    .firstOrNull { it.isShown && it.text.contains("Saved sentence 0.") }
                await { preview() != null }
                inst.runOnMainSync {
                    assertTrue(root.descendants().filterIsInstance<TextView>().none {
                        it.isShown && it.text == ctx.getString(R.string.overview_heading) })
                    player = root.descendants().filterIsInstance<dev.koememo.phone.playback.presentation.RecordingPlayer>().single()
                }
                names.saveOverview(dir, null, SavedOverview(value, false, "test"))
                await { root.descendants().filterIsInstance<TextView>().any { it.isShown && it.text == value.summary } }
                inst.runOnMainSync {
                    val text = root.descendants().filterIsInstance<TextView>()
                        .filter { it.isShown }.map { it.text.toString() }.toList()
                    val summary = text.indexOf(value.summary)
                    val keyword = text.indexOfFirst { it.contains("旧车站") && it.contains(ctx.getString(R.string.overview_from_transcript)) }
                    assertTrue(summary >= 0 && keyword > summary && text.indexOfFirst { it.contains("Saved sentence 0.") } > keyword)
                    assertEquals(title, root.descendants().filterIsInstance<com.google.android.material.appbar.MaterialToolbar>().single().title)
                    assertTrue((requireNotNull(preview()).parent as View).performClick())
                }
                await {
                    list = player.rootView.descendants().filterIsInstance<android.widget.ListView>().single()
                    list.count == 48 && player.isCollapsed
                }
                inst.runOnMainSync {
                    assertTrue("Text opens with the player docked", player.isCollapsed)
                    val area = list.parent as View
                    assertEquals(0, (area.layoutParams as android.widget.FrameLayout.LayoutParams).bottomMargin)
                    player.setCollapsed(false)
                }
                await { player.isShown && !player.isCollapsed && player.height > 0 &&
                    ((list.parent as View).layoutParams as android.widget.FrameLayout.LayoutParams).bottomMargin == player.height }
                inst.runOnMainSync { player.setCollapsed(true) }
                await { player.isCollapsed && ((list.parent as View).layoutParams as android.widget.FrameLayout.LayoutParams).bottomMargin == 0 }
                inst.runOnMainSync { list.setSelection(list.count - 1) }
                await { list.firstVisiblePosition >= 30 }
                await { list.lastVisiblePosition == list.count - 1 && list.paddingBottom >= player.height }
                inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                await { player.rootView === root && preview() != null }
                inst.runOnMainSync { (screen as TranscriptionActivity).onBackPressedDispatcher.onBackPressed() }
                inst.waitForIdleSync()
                library.onActivity {
                    assertEquals(title, it.window.decorView.descendants().filterIsInstance<android.widget.SearchView>().single().query.toString())
                }
            }
        } finally {
            inst.removeMonitor(monitor)
            inst.runOnMainSync { reader?.finish() }
            names.save(dir, "")
            names.overviews.edit().remove(dir.relativeTo(File(ctx.filesDir, "audio")).invariantSeparatorsPath).commit()
            dir.deleteRecursively()
        }
    }

    @Test fun aGeneratedTitleIsSearchableWithoutOverwritingManualOrOtherRunNames() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.filesDir, "audio/test-overview/" + UUID.randomUUID())
        val names = RecordingNames(ctx)
        val value = RecordingOverview("去东岸", listOf("旧车站", "周六"), "约好周六在旧车站见面。",
            mapOf("旧车站" to listOf("old station", "旧駅")))
        names.save(dir, "手工标题", "morning")
        try {
            names.saveOverview(dir, "morning", SavedOverview(value, false, "test"))
            assertEquals("手工标题", names.get(dir, "morning"))
            assertNull(names.get(dir, "evening"))
            assertNull(names.get(dir))
            val stored = requireNotNull(names.overview(dir, "morning"))
            assertEquals(value, stored.value)
            assertTrue(sessionRow(dir, "", Locale.CHINA, names.get(dir, "morning"), keywords = stored.value.keywords).matches("旧车站"))
            names.save(dir, "", "morning")
            assertEquals("去东岸", names.get(dir, "morning"))
        } finally {
            names.save(dir, "", "morning")
            names.overviews.edit().remove("test-overview/${dir.name}#morning").commit()
        }
    }
}
