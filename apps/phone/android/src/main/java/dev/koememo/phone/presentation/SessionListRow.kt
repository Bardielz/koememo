package dev.koememo.phone.presentation

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.sessions.BrowserRow
import dev.koememo.phone.sessions.isPhoneSession
import java.time.format.DateTimeFormatter
import com.google.android.material.R as MaterialR

internal fun View.roundedSurface(colorAttr: Int, radiusDp: Int) = GradientDrawable().apply {
    cornerRadius = dp(radiusDp).toFloat()
    setColor(MaterialColors.getColor(this@roundedSurface, colorAttr))
}

/** The heading is part of its first row so list positions remain stable when returning from a session. */
internal class SessionListRow(context: Context) : LinearLayout(context) {
    private val day = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleSmall)
        setPaddingRelative(dp(20), dp(12), dp(16), dp(2))
        isAccessibilityHeading = true
    }
    private val icon = ImageView(context).apply {
        setPadding(dp(9), dp(9), dp(9), dp(9))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val title = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleMedium)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val detail = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyMedium)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
    }
    private val target = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(68)
        setPaddingRelative(dp(20), dp(6), dp(16), dp(6))
        isFocusable = true
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        setBackgroundResource(ripple.resourceId)
        addView(icon, LayoutParams(dp(40), dp(40)))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(title)
            addView(detail)
        }, LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_next)
            imageTintList = ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(dp(20), dp(20)))
    }

    init {
        orientation = VERTICAL
        addView(day)
        addView(target)
    }

    fun bind(item: BrowserRow, dayLabel: String?, time: DateTimeFormatter, open: () -> Unit) {
        day.text = dayLabel
        day.visibility = if (dayLabel == null) View.GONE else View.VISIBLE
        val phone = item.file.isPhoneSession()
        icon.setImageResource(if (phone) R.drawable.ic_mic else R.drawable.ic_watch)
        icon.background = icon.roundedSurface(if (phone) MaterialR.attr.colorPrimaryContainer else MaterialR.attr.colorSecondaryContainer, 16)
        icon.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(icon, if (phone)
            MaterialR.attr.colorOnPrimaryContainer else MaterialR.attr.colorOnSecondaryContainer))
        val clock = item.recordedAt?.format(time)
        title.text = item.customName ?: clock?.let { context.getString(R.string.recording_at, it) } ?: item.title
        detail.text = if (item.customName != null && clock != null) "$clock · ${item.subtitle}" else item.subtitle
        val nameAndTime = listOfNotNull(item.customName, item.title).joinToString(" · ")
        target.contentDescription = context.getString(R.string.session_row_description, nameAndTime, item.subtitle)
        target.setOnClickListener { open() }
    }
}
