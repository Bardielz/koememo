package dev.koememo.phone

import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.RadioButton
import android.widget.SearchView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import com.google.android.material.appbar.MaterialToolbar
import dev.koememo.phone.sessions.presentation.BrowserRow
import dev.koememo.phone.sessions.presentation.SessionListRow
import java.time.format.DateTimeFormatter
import org.junit.Assert.*
import org.junit.Test

class LibrarySearchNavigationTest {
    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
        }
    }

    @Test fun quickPlayIsSeparateFromDetailsAndFollowsAvailabilityWhenRecycled() {
        ActivityScenario.launch(LibraryActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val item = BrowserRow(activity.filesDir, "test", "watch", "")
                val row = SessionListRow(activity)
                val taps = mutableListOf<Boolean>()
                fun show(available: Boolean) {
                    row.bind(item.copy(hasAudio = available), null, true, DateTimeFormatter.ISO_TIME) { taps.add(it) }
                }
                show(true)
                val play = row.descendants().filterIsInstance<ImageButton>().single()
                assertEquals(View.VISIBLE, play.visibility)
                assertTrue(play.performClick())
                assertTrue(row.descendants().single { it.isClickable && it !== play }.performClick())
                show(false)
                assertEquals(View.GONE, play.visibility)
                play.performClick()
                assertEquals(listOf(true, false), taps)
            }
        }
    }

    @Test fun searchAndSourceSurviveRecreationAndCanBeClearedTogether() {
        ActivityScenario.launch(LibraryActivity::class.java).use { scenario ->
            val query = "no-recording-with-this-test-name"
            scenario.onActivity { activity ->
                val views = activity.window.decorView.descendants()
                val menu = views.filterIsInstance<MaterialToolbar>().first().menu
                val action = (0 until menu.size()).map(menu::getItem)
                    .single { it.title == activity.getString(R.string.find_session) }
                assertTrue(views.filterIsInstance<RadioButton>().first().isShown)
                assertTrue(action.expandActionView())
                assertTrue(views.filterIsInstance<RadioButton>().first().isShown)
                views.filterIsInstance<SearchView>().single().setQuery(query, false)
                views.filterIsInstance<RadioButton>().single { it.text == activity.getString(R.string.watch_source) }.performClick()
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                val views = activity.window.decorView.descendants()
                val search = views.filterIsInstance<SearchView>().single()
                val toolbar = views.filterIsInstance<MaterialToolbar>().first()
                assertTrue(toolbar.hasExpandedActionView())
                assertEquals(query, search.query.toString())
                assertTrue(views.filterIsInstance<RadioButton>().single { it.text == activity.getString(R.string.watch_source) }.isChecked)
                val clear = views.filterIsInstance<TextView>().single { it.text == activity.getString(R.string.clear_recording_filters) }
                assertTrue(clear.performClick())
                assertFalse(toolbar.hasExpandedActionView())
                assertTrue(search.query.isEmpty())
                assertTrue(views.filterIsInstance<RadioButton>().single { it.text == activity.getString(R.string.source_all) }.isChecked)
                assertTrue(views.filterIsInstance<RadioButton>().first().isShown)
            }
        }
    }

    @Test fun selectedSourceRemainsAvailableAfterSearchCloses() {
        ActivityScenario.launch(LibraryActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val views = activity.window.decorView.descendants()
                val menu = views.filterIsInstance<MaterialToolbar>().first().menu
                val search = (0 until menu.size()).map(menu::getItem)
                    .single { it.title == activity.getString(R.string.find_session) }
                search.expandActionView()
                val buttons = views.filterIsInstance<RadioButton>().toList()
                val watch = buttons.single { it.text == activity.getString(R.string.watch_source) }
                watch.performClick()
                search.collapseActionView()
                assertTrue(watch.isChecked && watch.isShown)
                buttons.single { it.text == activity.getString(R.string.source_all) }.performClick()
                assertTrue(watch.isShown && !watch.isChecked)
            }
        }
    }
}
