package dev.koememo.phone.transcription.presentation

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.*
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.transcription.application.LiveCaptionSession
import dev.koememo.phone.transcription.domain.LiveLine

internal class RecordedCaptionsAdapter(private val context: Context) : BaseAdapter() {
    var lines: List<LiveLine> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }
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
