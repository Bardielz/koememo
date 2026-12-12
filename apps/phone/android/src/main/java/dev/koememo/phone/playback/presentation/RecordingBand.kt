package dev.koememo.phone.playback.presentation

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.LinearGradient
import android.graphics.Paint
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

/** Render the print at the size of the inset, independent of the transport's playhead. */
internal fun View.recordingBand(words: List<String>): LayerDrawable {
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
private class BandPrint(view: View, words: List<String>) : ShapeDrawable.ShaderFactory() {
    private val density = view.resources.displayMetrics.density
    private val terms = words.map(String::trim).filter(String::isNotEmpty).distinct().take(9)
    private val paper = intArrayOf(R.color.koe_band_warm, R.color.koe_band_center, R.color.koe_band_cool)
        .map { view.context.getColor(it) }.toIntArray()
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
        val wash = LinearGradient(0f, h, w, 0f, paper, null, Shader.TileMode.CLAMP)
        val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = wash }
        canvas.drawRect(0f, 0f, w, h, brush)
        // Keep the timeline clear, even when large type puts the clocks in a second row.
        // These small local motifs are only drawn when the background changes.
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            strokeWidth = 1.25f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val offset = terms.hashCode() and 3
        val columns = (w / 48f).roundToInt().coerceAtLeast(1)
        val pitch = w / columns
        var word = 0
        for (row in 0..2) {
            val y = h - 58f + row * 25f
            if (y < 40f) continue
            for (col in 0..columns) {
                val x = pitch * (col + if (row == 1) 0.16f else 0.5f)
                val center = kotlin.math.abs(x - w / 2)
                // The main play button, skip buttons and collapse arrow have clear space.
                if (center < 32 || row == 1 && (center < 82 || x > w - 56)) continue
                val index = row * 3 + col
                canvas.save()
                canvas.translate(x, y)
                canvas.rotate(if (index % 2 == 0) -14f else 10f)
                if (terms.isNotEmpty() && index % 2 == 0) {
                    val term = terms[word++ % terms.size]
                    pen.style = Paint.Style.FILL
                    pen.textSize = 11f
                    pen.textAlign = Paint.Align.CENTER
                    pen.textSize *= (pitch * 0.9f / pen.measureText(term).coerceAtLeast(1f)).coerceAtMost(1f)
                    if (pen.textSize >= 8f) {
                        canvas.drawText(term, 0f, -(pen.ascent() + pen.descent()) / 2, pen)
                        canvas.restore()
                        continue
                    }
                }
                pen.style = Paint.Style.STROKE
                drawAudioMark(canvas, pen, (offset + row + col / 2) % 4)
                canvas.restore()
            }
        }
    }

    private fun drawAudioMark(canvas: Canvas, pen: Paint, mark: Int) {
        when (mark) {
            0 -> { // Microphone
                canvas.drawRoundRect(-2.5f, -7f, 2.5f, 1f, 2.5f, 2.5f, pen)
                canvas.drawArc(-5f, -6f, 5f, 4f, 0f, 180f, false, pen)
                canvas.drawLine(0f, 4f, 0f, 7f, pen)
            }
            1 -> { // Eighth note
                canvas.drawOval(-5f, 1f, 1f, 6f, pen)
                canvas.drawLine(1f, 3f, 1f, -7f, pen)
                canvas.drawLine(1f, -7f, 5f, -4f, pen)
            }
            2 -> { // Sound
                for (i in -2..2) {
                    val height = 7f - kotlin.math.abs(i) * 2.5f
                    canvas.drawLine(i * 3f, -height, i * 3f, height, pen)
                }
            }
            else -> { // Headphones
                canvas.drawArc(-6f, -6f, 6f, 6f, 180f, 180f, false, pen)
                for (x in listOf(-6f, 3f)) canvas.drawRoundRect(x, 0f, x + 3f, 6f, 1f, 1f, pen)
            }
        }
    }
}
