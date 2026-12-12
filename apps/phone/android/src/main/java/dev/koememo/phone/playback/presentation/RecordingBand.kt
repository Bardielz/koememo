package dev.koememo.phone.playback.presentation

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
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
private enum class PrintRow(val fromBottom: Float, val size: Float, val gap: Float, val face: Typeface) {
    KEYWORD(58f, 13f, 20f, Typeface.create("sans-serif-medium", Typeface.NORMAL)),
    TRANSLATION(33f, 12f, 16f, Typeface.create("serif", Typeface.ITALIC)),
    CAPTION(10f, 10f, 18f, Typeface.SANS_SERIF),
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
        canvas.drawColor(paper)
        if (keywords.isEmpty()) return
        val pen = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { color = ink }
        val center = w / 2
        for (row in PrintRow.entries) {
            val y = h - row.fromBottom
            if (y < 42f || (stackedClock && row == PrintRow.KEYWORD)) continue
            pen.typeface = row.face
            pen.textSize = row.size
            pen.letterSpacing = if (row == PrintRow.CAPTION) 0.08f else 0.02f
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
                var skipped = 0
                while (x < right && skipped < terms.size) {
                    val term = terms[index++ % terms.size]
                    val width = pen.measureText(term)
                    if (width <= 0f || x + width > right) {
                        skipped++
                        continue
                    }
                    canvas.save()
                    canvas.rotate(-6f, x + width / 2, y)
                    canvas.drawText(term, x, y - (pen.ascent() + pen.descent()) / 2, pen)
                    canvas.restore()
                    x += width + row.gap
                    skipped = 0
                    if (terms.size == 1) break
                }
            }
            val indent = when {
                middle && rtl -> edge
                middle -> 22f
                row == PrintRow.CAPTION -> 17f
                else -> 12f
            }
            printRun(indent, center - clearance)
            printRun(center + clearance, w - if (rtl) 12f else edge)
        }
    }
}
