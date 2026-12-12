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
            assertTrue(ColorUtils.calculateContrast(color(MaterialR.attr.colorOnSurfaceVariant), surface) >= 4.5)
            assertTrue(ColorUtils.calculateContrast(primary, surface) >= 4.5)
            val secondary = color(MaterialR.attr.colorOnSurfaceVariant)
            val ink = color(MaterialR.attr.colorOnSurface)
            fun contrast(foreground: Int, background: Int, minimum: Double = 4.5) {
                val ratio = ColorUtils.calculateContrast(foreground, background)
                assertTrue("Expected contrast >= $minimum but got $ratio", ratio >= minimum)
            }
            contrast(ink, color(MaterialR.attr.colorSurfaceContainerLow))
            contrast(ink, color(MaterialR.attr.colorSurfaceContainerLowest))
            contrast(color(MaterialR.attr.colorTertiary), color(MaterialR.attr.colorSurfaceContainerLowest), 3.0)
            contrast(color(MaterialR.attr.colorSecondary), surface, 3.0)
            contrast(context.getColor(R.color.koe_sync_retry), surface, 3.0)
            contrast(secondary, color(MaterialR.attr.colorSurfaceContainerHigh))
            contrast(primary, color(MaterialR.attr.colorPrimaryContainer))
            contrast(color(MaterialR.attr.colorOnSecondaryContainer), color(MaterialR.attr.colorSecondaryContainer))
            val band = context.getColor(R.color.koe_band_center)
            val page = ColorUtils.calculateLuminance(surface)
            val dark = night == Configuration.UI_MODE_NIGHT_YES
            assertEquals(surface, color(android.R.attr.colorBackground))
            assertTrue(if (dark) page in 0.005..0.025 else page in 0.88..0.97)
            val panel = ColorUtils.calculateLuminance(band)
            assertTrue(if (dark) panel > page else panel < page)
            contrast(ink, surface, 7.0)
            val print = context.getColor(R.color.koe_band_ink)
            val opacity = android.graphics.Color.alpha(print) / 255f
            if (night == Configuration.UI_MODE_NIGHT_YES) {
                assertTrue(opacity in 0.04f..0.08f)
                assertEquals(android.graphics.Color.WHITE, ColorUtils.setAlphaComponent(print, 255))
            } else {
                assertTrue(opacity in 0.03f..0.06f)
                assertEquals(android.graphics.Color.BLACK, ColorUtils.setAlphaComponent(print, 255))
            }
            contrast(ink, band)
            contrast(secondary, band)
            contrast(primary, band, 3.0)
            val tints = context.resources.phoneColors(R.array.transcript_speaker_tints)
            val swatches = context.resources.phoneColors(R.array.transcript_speaker_swatches)
            assertEquals(tints.size, swatches.size)
            assertEquals(tints.size, tints.distinct().size)
            for (index in tints.indices) {
                assertTrue(ColorUtils.calculateContrast(color(MaterialR.attr.colorOnSurface), tints[index]) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(color(MaterialR.attr.colorOnSurfaceVariant), tints[index]) >= 4.5)
                contrast(primary, tints[index])
                contrast(swatches[index], surface, 3.0)
                contrast(swatches[index], color(MaterialR.attr.colorSurfaceContainerHigh), 3.0)
            }
        }
    }
}
