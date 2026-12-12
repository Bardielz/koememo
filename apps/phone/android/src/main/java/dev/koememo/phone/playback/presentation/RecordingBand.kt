package dev.koememo.phone.playback.presentation

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RoundRectShape
import android.view.View
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import kotlin.math.roundToInt

internal const val RECORDING_BAND_INSET_DP = 6

internal data class BandText(val keywords: List<String>, val translations: List<String> = emptyList())

// Sizes are in logical artwork coordinates, independent of the system text scale.
private enum class PrintRow(val fromBottom: Float, val size: Float, val gap: Float, val indent: Float) {
    KEYWORD(56f, 13f, 18f, 10f),
    TRANSLATION(34f, 11f, 16f, 25f),
    CAPTION(12f, 11f, 18f, 14f),
}

/** Render the print at the size of the inset, independent of the transport's playhead. */
internal fun View.recordingBand(words: BandText): LayerDrawable {
    val inset = dp(RECORDING_BAND_INSET_DP)
    val radius = dp(20).toFloat()
    // A borderless margin matching the page keeps both corner arcs concentric.
    val margin = GradientDrawable().apply {
        cornerRadius = radius + inset
        setColor(context.getColor(R.color.koe_surface))
    }
    val print = ShapeDrawable(RoundRectShape(FloatArray(8) { radius }, null, null)).apply {
        paint.isFilterBitmap = true
        shaderFactory = BandPrint(this@recordingBand, words)
    }
    return LayerDrawable(arrayOf(margin, print)).apply {
        setLayerInset(1, inset, inset, inset, inset)
    }
}

/** One bounded texture per visible band. A resize reuses the texture when only the inset moves. */
private class BandPrint(view: View, words: BandText) : ShapeDrawable.ShaderFactory() {
    private val stackedClock = view.resources.configuration.run { screenWidthDp / fontScale < 360 }
    private val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val density = view.resources.displayMetrics.density
    private val keywords = words.keywords.map(String::trim).filter(String::isNotEmpty).distinct().take(9)
    private val translations = words.translations.map(String::trim).filter(String::isNotEmpty).distinct()
        .filterNot { it in keywords }.take(6)
    private val paper = view.context.getColor(R.color.koe_band_center)
    private val ink = view.context.getColor(R.color.koe_band_ink)
    private var texture: BitmapShader? = null
    private var lastWidth = 0
    private var lastHeight = 0

    override fun resize(width: Int, height: Int): Shader? {
        if (width <= 0 || height <= 0) return null
        if (lastWidth == width && lastHeight == height) return texture
        val scale = minOf(1f, 1536f / width, 768f / height)
        val bitmap = Bitmap.createBitmap((width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val w = width / density
        val h = height / density
        val canvas = Canvas(bitmap)
        canvas.scale(bitmap.width / w, bitmap.height / h)
        drawPrint(canvas, w, h)
        lastWidth = width
        lastHeight = height
        return BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height) })
            texture = this
        }
    }

    private fun drawPrint(canvas: Canvas, w: Float, h: Float) {
        if (keywords.isEmpty() || h <= 56f) {
            canvas.drawColor(paper)
            return
        }
        val pen = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = ink
            typeface = Typeface.SANS_SERIF
            letterSpacing = 0.08f
        }
        val center = w / 2
        for (row in PrintRow.entries) {
            val y = h - row.fromBottom
            if (y < 42f || (stackedClock && row == PrintRow.KEYWORD)) continue
            pen.textSize = row.size
            val terms = when (row) {
                PrintRow.KEYWORD -> keywords
                PrintRow.TRANSLATION -> translations.ifEmpty { keywords.drop(1) + keywords.first() }
                PrintRow.CAPTION -> translations.drop(1) + keywords.drop(1) + keywords.first()
            }
            // Split each baseline around the controls. The middle row must also
            // avoid the 15-second skips and the collapse arrow on the trailing edge.
            val middle = row == PrintRow.TRANSLATION
            val clearance = if (middle) 78f else 35f
            val edge = if (middle) 56f else 12f
            var index = 0
            fun printRun(left: Float, right: Float) {
                var x = left
                // Try each word at most once on this side. A single short word
                // must not fill every gap left by a longer phrase.
                val limit = index + terms.size
                while (x < right && index < limit) {
                    val term = terms[index++ % terms.size]
                    val width = pen.measureText(term)
                    // Bound the vertical extent of the tilted word within its row.
                    if (width <= 0f || width > 88f || x + width > right) continue
                    canvas.save()
                    canvas.rotate(-15f, x + width / 2, y)
                    canvas.drawText(term, x, y - (pen.ascent() + pen.descent()) / 2, pen)
                    canvas.restore()
                    x += width + row.gap
                }
            }
            printRun(if (middle && rtl) edge else row.indent, center - clearance)
            printRun(center + clearance + (row.indent - 10f) / 2, w - if (rtl) 12f else edge)
        }
        // Apply both masks to the ink once, before adding the opaque paper.
        // Neither the controls nor the actual transcript are part of this bitmap.
        val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        val alpha = intArrayOf(0, -1, -1, 0)
        val side = minOf(34f / w, 0.25f)
        mask.shader = LinearGradient(0f, 0f, w, 0f, alpha,
            floatArrayOf(0f, side, 1f - side, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, mask)
        val top = maxOf(40f, h - if (stackedClock) 50f else 72f)
        mask.shader = LinearGradient(0f, top, 0f, h, alpha,
            floatArrayOf(0f, 0.24f, 0.75f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, mask)
        canvas.drawColor(paper, PorterDuff.Mode.DST_OVER)
    }
}
