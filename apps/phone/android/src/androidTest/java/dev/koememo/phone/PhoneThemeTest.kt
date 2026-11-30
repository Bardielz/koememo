package dev.koememo.phone

import android.content.res.Configuration
import dev.koememo.phone.presentation.phoneColors
import android.util.TypedValue
import android.view.ContextThemeWrapper
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.R as MaterialR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneThemeTest {
    @Test fun textAndActionColorsStayReadableInLightAndDark() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val config = Configuration(base.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            }
            val context = ContextThemeWrapper(base.createConfigurationContext(config), R.style.PhoneTheme)
            fun color(attr: Int): Int {
                val value = TypedValue()
                assertTrue(context.theme.resolveAttribute(attr, value, true))
                return if (value.resourceId == 0) value.data else context.getColor(value.resourceId)
            }
            val primary = color(androidx.appcompat.R.attr.colorPrimary)
            assertEquals(context.getColor(R.color.koe_primary), primary)
            val surface = color(MaterialR.attr.colorSurface)
            assertTrue(ColorUtils.calculateContrast(color(MaterialR.attr.colorOnTertiary), color(MaterialR.attr.colorTertiary)) >= 4.5)
            assertTrue(ColorUtils.calculateContrast(color(MaterialR.attr.colorOnPrimary), primary) >= 4.5)
            assertTrue(ColorUtils.calculateContrast(color(MaterialR.attr.colorOnSurface), surface) >= 4.5)
            assertTrue(ColorUtils.calculateContrast(color(MaterialR.attr.colorOnSurfaceVariant), surface) >= 4.5)
            assertTrue(ColorUtils.calculateContrast(primary, surface) >= 4.5)
            val tints = context.resources.phoneColors(R.array.transcript_speaker_tints)
            val swatches = context.resources.phoneColors(R.array.transcript_speaker_swatches)
            assertEquals(tints.size, swatches.size)
            assertEquals(tints.size, tints.distinct().size)
            for (index in tints.indices) {
                assertTrue(ColorUtils.calculateContrast(color(MaterialR.attr.colorOnSurface), tints[index]) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(color(MaterialR.attr.colorOnSurfaceVariant), tints[index]) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(swatches[index], surface) >= 3.0)
            }
        }
    }
}
