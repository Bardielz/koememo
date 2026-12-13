package dev.koememo.phone.settings.presentation

import android.os.Build
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import dev.koememo.phone.R
import dev.koememo.phone.presentation.*
import com.google.android.material.R as M

internal fun PhoneActivity.showAppearance(): BottomSheetDialog {
    val screen = this
    val current = appearance
    val dialog = BottomSheetDialog(this)
    dialog.styleSheet(this)
    val column = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(24))
    }
    fun title(id: Int, heading: Boolean = false) = TextView(screen).apply {
        setText(id)
        setTextAppearance(if (heading) R.style.KoeHeading else R.style.KoeSection)
        if (!heading) setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
        isAccessibilityHeading = true
        setPaddingRelative(dp(4), dp(if (heading) 0 else 12), dp(4), dp(8))
        column.addView(this)
    }
    fun choices(labels: List<String>, initial: Int): () -> Int {
        var selected = initial
        val row = LinearLayout(screen).apply {
            orientation = if (resources.configuration.fontScale > 1.25f ||
                resources.configuration.screenWidthDp < 360) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            background = roundedSurface(M.attr.colorSurfaceContainer, 24)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            column.addView(this)
        }
        val options = labels.map { label ->
            MaterialButton(screen, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                text = label
                isAllCaps = false
                textSize = 14f
                minimumWidth = 0
                minWidth = 0
                minHeight = dp(48)
                insetTop = 0
                insetBottom = 0
                cornerRadius = dp(22)
                isCheckable = true
                setPadding(dp(3), dp(3), dp(3), dp(3))
                row.addView(this, if (row.orientation == LinearLayout.HORIZONTAL)
                    LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-1, -2))
            }
        }
        fun paint() = options.forEachIndexed { index, button ->
            val active = index == selected
            button.isChecked = active
            button.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (active) MaterialColors.getColor(button, M.attr.colorSurfaceContainerLowest) else android.graphics.Color.TRANSPARENT)
            button.setTextColor(MaterialColors.getColor(button,
                if (active) androidx.appcompat.R.attr.colorPrimary else M.attr.colorOnSurfaceVariant))
        }
        options.forEachIndexed { i, button -> button.setOnClickListener {
            if (selected != i && current.haptics) button.selectionFeedback()
            selected = i
            paint()
        } }
        paint()
        return { selected }
    }
    fun toggle(label: Int, value: Boolean, available: Boolean = true) = MaterialSwitch(screen).apply {
        setText(label)
        setTextAppearance(R.style.KoeBody)
        minHeight = dp(50)
        switchPadding = dp(12)
        isChecked = value
        visibility = if (available) View.VISIBLE else View.GONE
        column.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
    title(R.string.appearance_title, true)
    title(R.string.appearance_style)
    val skin = choices(listOf(getString(R.string.appearance_auto), "KoeMemo", "ColorOS"), current.skin.ordinal)
    title(R.string.appearance_tone)
    val tone = choices(listOf(getString(R.string.appearance_auto), getString(R.string.appearance_light),
        getString(R.string.appearance_dark)), current.tone.ordinal)
    title(R.string.appearance_effects)
    val accent = toggle(R.string.appearance_accent, current.accent, Build.VERSION.SDK_INT >= 31)
    val blur = toggle(R.string.appearance_blur, current.blur, Build.VERSION.SDK_INT >= 31)
    val haptics = toggle(R.string.appearance_haptic, current.haptics)
    val reduced = toggle(R.string.appearance_reduced, current.reduced)
    column.addView(MaterialButton(this).apply {
        setText(R.string.appearance_apply)
        setOnClickListener {
            val updated = PhoneAppearance(Skin.entries[skin()], Tone.entries[tone()], blur.isChecked,
                accent.isChecked, haptics.isChecked, reduced.isChecked)
            dialog.dismiss()
            if (updated != current) {
                updated.save(screen)
                screen.recreate()
            }
        }
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = column.dp(12) })
    dialog.setContentView(ScrollView(this).apply { addView(column) })
    dialog.behavior.skipCollapsed = true
    dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    dialog.show()
    return dialog
}
