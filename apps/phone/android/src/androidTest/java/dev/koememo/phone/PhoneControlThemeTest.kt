package dev.koememo.phone

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlThemeTest {
    @Test fun nativeAndMaterialControlsShareLegibleRolesInBothThemes() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val config = Configuration(base.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            }
            val theme = ContextThemeWrapper(base.createConfigurationContext(config), R.style.PhoneTheme)
            val view = TextView(theme)
            fun color(attr: Int) = MaterialColors.getColor(view, attr)
            val surface = color(MaterialR.attr.colorSurface)
            assertEquals(color(androidx.appcompat.R.attr.colorPrimary), color(android.R.attr.colorControlActivated))
            assertEquals(color(MaterialR.attr.colorOnSurfaceVariant), color(android.R.attr.colorControlNormal))
            assertTrue(ColorUtils.calculateContrast(color(MaterialR.attr.colorOnSurfaceVariant), surface) >= 4.5)
            val text = theme.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary, android.R.attr.textColorSecondary))
            try {
                val enabled = intArrayOf(android.R.attr.state_enabled)
                assertEquals(color(MaterialR.attr.colorOnSurface), text.getColorStateList(0)!!.getColorForState(enabled, 0))
                assertEquals(color(MaterialR.attr.colorOnSurfaceVariant), text.getColorStateList(1)!!.getColorForState(enabled, 0))
            } finally { text.recycle() }
        }
    }
}
