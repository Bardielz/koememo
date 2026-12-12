package dev.koememo.phone

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.playback.presentation.BandText
import dev.koememo.phone.playback.presentation.recordingBand
import dev.koememo.phone.presentation.dp
import org.junit.Assert.*
import org.junit.Test

class RecordingBandTest {
    @Test fun keywordPrintSurvivesResizeWithoutLeakingOutsideTheRoundedFrame() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = View(ContextThemeWrapper(instrumentation.targetContext, R.style.PhoneTheme))
            val words = BandText(listOf("街区", "渡口"), listOf("Neighborhood", "街並み"))
            val band = view.recordingBand(words)
            fun render(width: Int, drawable: android.graphics.drawable.Drawable = band, height: Int = 120): Bitmap {
                val image = Bitmap.createBitmap(view.dp(width), view.dp(height), Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, image.width, image.height)
                drawable.draw(Canvas(image))
                for (x in listOf(0, image.width - 1)) for (y in listOf(0, image.height - 1)) {
                    assertEquals(0, Color.alpha(image.getPixel(x, y)))
                }
                return image
            }
            val original = render(352)
            // Text must not cross the clocks or seek bar, including
            // the taller layout used when the clocks wrap below the seek bar.
            for (height in listOf(120, 166)) {
                fun timeline(b: Bitmap) = Bitmap.createBitmap(b, 0, 0, b.width, view.dp(height - 80))
                val plain = render(352, view.recordingBand(BandText(emptyList())), height)
                val printed = render(352, height = height)
                assertFalse(printed.sameAs(plain))
                assertTrue(timeline(printed).sameAs(timeline(plain)))
            }
            val plain = render(352, view.recordingBand(BandText(emptyList())))
            assertTrue(plain.sameAs(render(352, view.recordingBand(BandText(listOf("单词".repeat(24)))))))
            assertFalse(original.sameAs(render(352, view.recordingBand(words.copy(translations = emptyList())))))
            assertFalse(original.sameAs(render(352, view.recordingBand(words.copy(keywords = words.keywords.reversed())))))
            val short = BandText(listOf("风声"))
            val mixed = BandText(listOf("长句".repeat(24), "风声"))
            assertTrue(render(352, view.recordingBand(short)).sameAs(render(352, view.recordingBand(mixed))))
            render(240)
            assertTrue(original.sameAs(render(352)))
            assertTrue(original.sameAs(render(352, view.recordingBand(words))))
        }
    }
}
