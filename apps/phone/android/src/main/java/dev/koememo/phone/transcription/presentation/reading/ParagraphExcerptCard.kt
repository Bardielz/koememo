package dev.koememo.phone.transcription.presentation.reading

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp

internal data class ParagraphExcerpt(val title: String, val detail: String = "", val speakers: String = "") {
    companion object {
        fun from(text: String, speakers: String): ParagraphExcerpt {
            val plain = text.trim().replace(Regex("\\s+"), " ")
            val limit = plain.offsetByCodePoints(0, minOf(24, plain.codePointCount(0, plain.length)))
            val head = plain.substring(0, limit)
            val punctuation = head.indexOfFirst { it in "，。？！；：、,?!;:" }
            val cut = when {
                punctuation in 5 until limit -> punctuation + 1
                limit == plain.length -> limit
                head.lastIndexOf(' ') >= 5 -> head.lastIndexOf(' ')
                else -> limit
            }
            return ParagraphExcerpt(plain.take(cut).trim(), plain.drop(cut).trimStart(), speakers)
        }
    }
}

internal class ParagraphExcerptCard(context: Context, toggle: () -> Unit) : LinearLayout(context) {
    private val ink = MaterialColors.getColor(this, MaterialR.attr.colorOnSurface)
    private val secondary = MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant)
    private val title = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleSmall)
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(ink)
        ellipsize = TextUtils.TruncateAt.END
        maxLines = 1
    }
    private val detail = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyMedium)
        setTextColor(secondary)
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
    }
    private val meta = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_LabelSmall)
        setTextColor(secondary)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(4), 0, 0)
    }
    private val bookmark = ImageButton(context).apply {
        setBackgroundResource(android.R.color.transparent)
        imageTintList = ColorStateList.valueOf(secondary)
        scaleType = android.widget.ImageView.ScaleType.CENTER
        setOnClickListener { toggle() }
    }

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            setColor(MaterialColors.getColor(this@ParagraphExcerptCard, MaterialR.attr.colorSurfaceContainerHigh))
            setStroke(dp(1), MaterialColors.getColor(this@ParagraphExcerptCard, MaterialR.attr.colorOutlineVariant))
            cornerRadius = dp(12).toFloat()
        }
        setPaddingRelative(dp(12), 0, dp(4), dp(9))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LayoutParams(0, -2, 1f))
            addView(bookmark, LayoutParams(dp(48), dp(48)))
        })
        addView(detail, LayoutParams(-1, -2).apply { marginEnd = dp(8) })
        addView(meta, LayoutParams(-1, -2).apply { marginEnd = dp(8) })
    }

    fun bind(excerpt: ParagraphExcerpt, position: String, pinned: Boolean, saved: Boolean) {
        title.text = excerpt.title
        detail.text = excerpt.detail
        detail.visibility = if (excerpt.detail.isEmpty()) View.GONE else View.VISIBLE
        meta.text = listOf(position, excerpt.speakers).filter(String::isNotBlank).joinToString(" · ")
        bookmark.setImageResource(if (saved) R.drawable.ic_passage_saved else R.drawable.ic_passage_bookmark)
        bookmark.isSelected = saved
        bookmark.contentDescription = context.getString(if (saved) R.string.rail_remove_bookmark else R.string.rail_add_bookmark)
        bookmark.isEnabled = pinned
        bookmark.isFocusable = pinned
        importantForAccessibility = if (pinned) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
}
