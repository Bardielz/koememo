package dev.koememo.phone.transcription.presentation

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as MaterialR
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.roundedSurface
import dev.koememo.phone.transcription.application.LiveCaptionSession
import dev.koememo.phone.transcription.domain.LiveLine

internal class LiveCaptionPreview(context: Context) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        visibility = View.GONE
        background = roundedSurface(MaterialR.attr.colorSurfaceContainerLow, 16)
    }

    fun bind(lines: List<LiveLine>, play: (LiveLine) -> Unit) {
        removeAllViews()
        visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
        for (line in lines) {
            val seconds = line.start / LiveCaptionSession.RATE
            val stamp = context.getString(R.string.caption_timestamp, seconds / 60, seconds % 60)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPaddingRelative(dp(14), dp(10), dp(14), dp(10))
                minimumHeight = dp(48)
                isFocusable = true
                val attr = android.util.TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)
                setBackgroundResource(attr.resourceId)
                contentDescription = context.getString(R.string.session_row_description, stamp, line.text)
                setOnClickListener { play(line) }
            }
            row.addView(TextView(context).apply {
                text = stamp
                setTextAppearance(MaterialR.style.TextAppearance_Material3_LabelLarge)
                setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
                setPaddingRelative(0, 0, dp(12), 0)
            })
            row.addView(TextView(context).apply {
                setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyLarge)
                text = line.text
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(row)
        }
    }
}
