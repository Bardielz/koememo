package dev.koememo.phone.transcription.presentation

import android.content.Context
import android.widget.*
import dev.koememo.phone.presentation.dp

internal class CaptionRow(context: Context) : LinearLayout(context) {
    val time = TextView(context)
    val words = TextView(context)
    init {
        orientation = VERTICAL
        minimumHeight = dp(48)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        time.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
        words.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
        addView(time)
        addView(words)
    }
}
