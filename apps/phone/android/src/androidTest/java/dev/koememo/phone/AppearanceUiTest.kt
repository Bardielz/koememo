package dev.koememo.phone

import android.content.res.Configuration
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.presentation.*
import dev.koememo.phone.settings.presentation.showAppearance
import org.junit.Assert.*
import org.junit.Test

class AppearanceUiTest {
    @Test fun bothSkinsOpenInTheSameApkWithLocalDayNightModes() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val initial = PhoneAppearance.read(app)
        try {
            for (dark in listOf(false, true)) {
                val prefs = PhoneAppearance(if (dark) Skin.COLOR else Skin.KOE,
                    if (dark) Tone.DARK else Tone.LIGHT, accent = dark, reduced = true)
                prefs.save(app)
                ActivityScenario.launch(LibraryActivity::class.java).use { scenario ->
                    scenario.onActivity { activity ->
                        assertEquals(prefs, activity.look)
                        assertEquals(dark, activity.colorStyle)
                        assertEquals(dark, (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                            == Configuration.UI_MODE_NIGHT_YES)
                        val dialog = activity.showAppearance()
                        try { assertTrue(dialog.isShowing) } finally { dialog.dismiss() }
                    }
                }
            }
        } finally { initial.save(app) }
    }
}
