package dev.koememo.phone.sessions.presentation

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.roundedSurface
import dev.koememo.phone.sessions.infrastructure.SavedOverview

internal class RecordingOverviewPanel(context: Context) : LinearLayout(context) {
    private val body = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyLarge)
        setLineSpacing(0f, 1.12f)
        ellipsize = TextUtils.TruncateAt.END
        maxLines = 3
    }
    private val keywords = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_LabelLarge)
        setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
        setPaddingRelative(0, dp(8), 0, 0)
    }
    private val source = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodySmall)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        setPadding(0, dp(5), 0, 0)
    }
    private val toggle = ImageButton(context, null, android.R.attr.borderlessButtonStyle).apply {
        setImageResource(R.drawable.ic_expand_captions)
        setOnClickListener { expand(body.maxLines == 3) }
        visibility = GONE
    }

    private fun expand(expanded: Boolean) {
        body.maxLines = if (expanded) Int.MAX_VALUE else 3
        toggle.rotation = if (expanded) 0f else 180f
        toggle.contentDescription = context.getString(if (expanded) R.string.overview_collapse else R.string.overview_expand)
    }

    init {
        orientation = VERTICAL
        visibility = GONE
        background = roundedSurface(MaterialR.attr.colorSurfaceContainerLow, 20)
        setPaddingRelative(dp(16), 0, dp(16), dp(14))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            addView(TextView(context).apply {
                setText(R.string.overview_heading)
                setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleMedium)
                isAccessibilityHeading = true
            }, LayoutParams(0, -2, 1f))
            addView(toggle, LayoutParams(dp(48), dp(48)))
        })
        body.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val layout = body.layout ?: return@addOnLayoutChangeListener
            val overflow = layout.lineCount > 3 || (layout.lineCount > 0 && layout.getEllipsisCount(layout.lineCount - 1) > 0)
            toggle.visibility = if (overflow) VISIBLE else GONE
        }
        addView(body)
        addView(keywords)
        addView(source)
    }

    fun bind(saved: SavedOverview?) {
        visibility = if (saved == null) GONE else VISIBLE
        if (saved == null) return
        if (body.text.toString() != saved.value.summary) {
            expand(false)
            body.text = saved.value.summary
        }
        val note = if (saved.sampled) R.string.overview_from_excerpts else R.string.overview_from_transcript
        keywords.text = saved.value.keywords.filter { it.isNotBlank() }.joinToString("   ·   ")
        keywords.visibility = if (keywords.text.isEmpty()) GONE else VISIBLE
        source.setText(note)
    }
}
