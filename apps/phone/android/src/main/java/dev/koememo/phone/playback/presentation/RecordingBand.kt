package dev.koememo.phone.playback.presentation

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RoundRectShape
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.presentation.dp
import kotlin.math.ceil

internal const val RECORDING_BAND_INSET_DP = 6

/** A static, repeating print. Scrubbing and playback only move the controls above it. */
internal fun View.recordingBand(words: List<String>): LayerDrawable {
    val base = MaterialColors.getColor(this, MaterialR.attr.colorPrimaryContainer)
    val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MaterialColors.layer(base, MaterialColors.getColor(this@recordingBand, MaterialR.attr.colorOnPrimaryContainer), 0.10f)
        textSize = dp(11).toFloat()
    }
    val terms = words.map { TextUtils.ellipsize(it, ink, dp(116).toFloat(), TextUtils.TruncateAt.END).toString() }
    val cell = if (terms.isEmpty()) dp(26) else ceil(terms.maxOf(ink::measureText)).toInt() + dp(22)
    val pitch = if (terms.isEmpty()) dp(16) else dp(23)
    val rows = maxOf(2, (terms.size + 1) / 2)
    val tile = Bitmap.createBitmap(cell * 2, rows * pitch, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(tile)
    canvas.drawColor(base)
    for (row in 0 until rows) {
        // Repeat the last cell at the left edge so staggered rows join across tile boundaries.
        for (col in -1..1) {
            val x = (col + (row % 2) * 0.5f) * cell
            val y = (row + 0.7f) * pitch
            if (terms.isEmpty()) canvas.drawCircle(x + dp(2), y, resources.displayMetrics.density * 0.65f, ink)
            else canvas.drawText(terms[(row * 2 + Math.floorMod(col, 2)) % terms.size], x, y, ink)
        }
    }
    val outerRadius = dp(20).toFloat()
    val inset = dp(RECORDING_BAND_INSET_DP)
    val border = dp(1)
    // Subtract the inset in pixels after density rounding so the two arcs share their center.
    val innerRadius = outerRadius - inset
    val edge = GradientDrawable().apply {
        cornerRadius = outerRadius
        setColor(MaterialColors.layer(base, MaterialColors.getColor(this@recordingBand, MaterialR.attr.colorOutline), 0.24f))
    }
    val frame = GradientDrawable().apply {
        cornerRadius = outerRadius - border
        setColor(MaterialColors.getColor(this@recordingBand, MaterialR.attr.colorSurfaceContainerLow))
    }
    val print = ShapeDrawable(RoundRectShape(FloatArray(8) { innerRadius }, null, null)).apply {
        paint.isFilterBitmap = true
        paint.shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            setLocalMatrix(Matrix().apply { setRotate(-7f) })
        }
    }
    return LayerDrawable(arrayOf(edge, frame, print)).apply {
        paddingMode = LayerDrawable.PADDING_MODE_STACK
        setLayerInset(1, border, border, border, border)
        setLayerInset(2, inset, inset, inset, inset)
    }
}
