package dev.koememo.phone.transcription.presentation

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.transcription.application.LiveCaptionSession
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.phone.transcription.label

internal fun showCaptionSheet(context: Context, lines: List<LiveLine>, play: (LiveLine) -> Unit) {
    val dialog = BottomSheetDialog(context)
    val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(8))
    }
    column.addView(TextView(context).apply {
        setText(R.string.live_replay)
        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        isAccessibilityHeading = true
    })
    if (lines.isEmpty()) column.addView(TextView(context).apply { setText(R.string.live_empty) })
    else {
        val list = object : ListView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cap = resources.displayMetrics.heightPixels * 55 / 100
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(minOf(cap,
                    if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) cap
                    else MeasureSpec.getSize(heightMeasureSpec)), MeasureSpec.AT_MOST))
            }
        }
        list.isFastScrollEnabled = true
        list.adapter = object : BaseAdapter() {
            override fun getCount() = lines.size
            override fun getItem(position: Int) = lines[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView as? CaptionRow ?: CaptionRow(context)
                val line = getItem(position)
                val seconds = line.start / LiveCaptionSession.RATE
                row.time.text = context.getString(R.string.caption_timestamp, seconds / 60, seconds % 60)
                row.words.text = line.label(context)
                return row
            }
        }
        list.setOnItemClickListener { _, _, index, _ -> dialog.dismiss(); play(lines[index]) }
        column.addView(list)
    }
    column.addView(MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
        setText(R.string.close)
        setOnClickListener { dialog.dismiss() }
    }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END })
    dialog.setContentView(column)
    dialog.show()
}

private class CaptionRow(context: Context) : LinearLayout(context) {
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
