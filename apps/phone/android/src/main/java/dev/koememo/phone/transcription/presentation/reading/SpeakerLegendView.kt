package dev.koememo.phone.transcription.presentation.reading

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp

internal class SpeakerLegendView(context: Context) : HorizontalScrollView(context) {
    data class Entry(val id: Int, val name: String, val color: Int)

    private val strip = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setPaddingRelative(dp(12), 0, dp(12), 0)
    }
    private var displayed = emptyList<Entry>()
    private var selectedId: Int? = null
    private var onSelect: (Int?) -> Unit = {}
    private var onRename: ((Int) -> Unit)? = null

    init {
        visibility = GONE
        isHorizontalScrollBarEnabled = false
        addView(strip)
    }

    fun bind(entries: List<Entry>, selected: Int?, select: (Int?) -> Unit, rename: ((Int) -> Unit)?) {
        onSelect = select
        onRename = rename
        selectedId = selected
        if (entries != displayed) {
            displayed = entries.toList()
            strip.removeAllViews()
            if (entries.isNotEmpty()) {
                addOption(null)
                entries.forEach(::addOption)
            }
        }
        visibility = if (entries.isEmpty()) GONE else VISIBLE
        for (index in 0 until strip.childCount) {
            val option = strip.getChildAt(index) as RadioButton
            option.isChecked = option.tag == selected
        }
    }

    private fun addOption(entry: Entry?) {
        val option = RadioButton(context).apply {
            tag = entry?.id
            buttonDrawable = null
            minimumHeight = dp(48)
            minWidth = dp(48)
            gravity = Gravity.CENTER
            setSingleLine(true)
            setTextAppearance(MaterialR.style.TextAppearance_Material3_LabelLarge)
            text = entry?.name ?: context.getString(R.string.speaker_legend_all)
            val ink = MaterialColors.getColor(this, MaterialR.attr.colorOnSurface)
            setTextColor(ink)
            setPaddingRelative(dp(12), dp(4), dp(12), dp(4))
            val active = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(MaterialColors.getColor(this@SpeakerLegendView, MaterialR.attr.colorSurfaceContainerHigh))
                setStroke(dp(1), ink)
            }
            val base = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_checked), active)
                addState(intArrayOf(), GradientDrawable().apply { setColor(Color.TRANSPARENT) })
            }
            val mask = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Color.WHITE) }
            background = RippleDrawable(ColorStateList.valueOf(MaterialColors.getColor(this, android.R.attr.colorControlHighlight)), base, mask)
            if (entry != null) {
                val dot = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(entry.color)
                    setStroke(dp(1), ink)
                    setBounds(0, 0, dp(12), dp(12))
                }
                setCompoundDrawablesRelative(dot, null, null, null)
                compoundDrawablePadding = dp(6)
                if (onRename != null) {
                    setOnLongClickListener { onRename?.invoke(entry.id); true }
                    ViewCompat.replaceAccessibilityAction(this, AccessibilityActionCompat.ACTION_LONG_CLICK,
                        context.getString(R.string.speaker_legend_rename, entry.name)) { view, _ -> view.performLongClick() }
                }
            }
            setOnClickListener { onSelect(entry?.id?.takeUnless { it == selectedId }) }
        }
        strip.addView(option, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
    }
}
