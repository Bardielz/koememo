package dev.koememo.phone.sessions.presentation

import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.roundedSurface

internal const val OPEN_FULL_TRANSCRIPT = "openFullTranscript"

/** Both surfaces host the same transport. Opening the transcript does not reopen the audio. */
internal class RecordingTranscriptPanel(
    private val screen: AppCompatActivity,
    private val header: LinearLayout,
    private val reader: LinearLayout,
    private val readingFrame: FrameLayout,
    private val player: RecordingPlayer,
    summary: RecordingOverviewPanel,
    private val modeChanged: () -> Unit,
    private val onBack: () -> Unit,
) : ScrollView(screen) {
    private val playerSlot = FrameLayout(context)
    private val excerpt = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyMedium)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val preview = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        minimumHeight = dp(48)
        setPaddingRelative(dp(16), dp(10), dp(16), dp(12))
        isFocusable = true
        val ripple = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        setBackgroundResource(ripple.resourceId)
        addView(TextView(context).apply {
            setText(R.string.open_full_transcript)
            setTextAppearance(MaterialR.style.TextAppearance_Material3_LabelLarge)
            setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
        })
        addView(excerpt)
        visibility = GONE
        setOnClickListener { open() }
    }
    private var sheet: BottomSheetDialog? = null
    val expanded get() = sheet != null

    init {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedSurface(MaterialR.attr.colorSurfaceContainerLow, 16)
            clipToOutline = true
            addView(playerSlot, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(4), dp(4), dp(4), 0) })
            addView(preview)
        }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(summary)
            addView(card, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(8), dp(16), dp(16)) })
        })
        playerSlot.addView(player, FrameLayout.LayoutParams(-1, -2))
    }

    fun bind(text: String, hasRows: Boolean) {
        if (excerpt.text != text) excerpt.text = text
        excerpt.visibility = if (text.isEmpty()) GONE else VISIBLE
        preview.visibility = if (hasRows) VISIBLE else GONE
    }

    fun open() {
        if (expanded || screen.isFinishing || screen.isDestroyed) return
        val host = header.parent as LinearLayout
        val detailScroll = scrollY
        val dialog = BottomSheetDialog(screen)
        val restoreFocus = preview.hasFocus()
        sheet = dialog
        host.removeView(header)
        playerSlot.removeView(player)
        readingFrame.addView(player, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            accessibilityPaneTitle = context.getString(R.string.full_transcript)
            addView(header)
            addView(reader, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        dialog.setContentView(content)
        dialog.setOnShowListener {
            val surface = dialog.findViewById<FrameLayout>(MaterialR.id.design_bottom_sheet) ?: return@setOnShowListener
            surface.layoutParams.height = ViewGroup.LayoutParams.MATCH_PARENT
            surface.requestLayout()
            dialog.behavior.skipCollapsed = true
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.setOnDismissListener {
            sheet = null
            content.removeView(header)
            content.removeView(reader)
            readingFrame.removeView(player)
            if (screen.isDestroyed || screen.isFinishing) return@setOnDismissListener
            host.addView(header, 0)
            playerSlot.addView(player, FrameLayout.LayoutParams(-1, -2))
            modeChanged()
            if (restoreFocus && preview.isShown) preview.requestFocus()
            post { scrollTo(0, detailScroll) }
        }
        dialog.show()
        dialog.onBackPressedDispatcher.addCallback(dialog, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = onBack()
        })
        modeChanged()
    }

    fun close() = sheet?.dismiss()
}
