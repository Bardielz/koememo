package dev.koememo.phone.transcription.presentation

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.presentation.dp

internal class CaptionRow(context: Context) : LinearLayout(context) {
    val time = TextView(context)
    val words = TextView(context)
    val sensorSummary = TextView(context)
    init {
        orientation = VERTICAL
        isScreenReaderFocusable = true
        minimumHeight = dp(48)
        setPaddingRelative(dp(14), dp(6), dp(14), dp(6))
        for (label in listOf(time, sensorSummary)) {
            label.setTextAppearance(MaterialR.style.TextAppearance_Material3_LabelMedium)
            label.setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        }
        words.setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyLarge)
        words.typeface = Typeface.SERIF
        words.setLineSpacing(0f, 1.22f)
        sensorSummary.visibility = View.GONE
        addView(time)
        addView(words)
        addView(sensorSummary)
    }
}
