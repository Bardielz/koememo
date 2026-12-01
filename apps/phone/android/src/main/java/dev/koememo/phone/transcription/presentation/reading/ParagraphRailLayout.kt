package dev.koememo.phone.transcription.presentation.reading

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.AdapterView
import android.widget.LinearLayout
import android.widget.ListView
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.transcription.presentation.CaptionRow

/** Extend the narrow dial into adjacent whitespace while leaving printed words and header controls tappable. */
internal class ParagraphRailLayout(context: Context, private val rail: ParagraphRail, private val list: ListView) : LinearLayout(context) {
    private var forwarding = false

    init { isMotionEventSplittingEnabled = false }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            forwarding = rail.visibility == View.VISIBLE && besideRail(event.x.toInt()) && inTextMargin(event)
        }
        if (!forwarding) return super.dispatchTouchEvent(event)
        val local = MotionEvent.obtain(event)
        local.offsetLocation(-rail.left.toFloat(), -rail.top.toFloat())
        return try {
            rail.dispatchTouchEvent(local)
        } finally {
            local.recycle()
            if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_UP) forwarding = false
        }
    }

    private fun besideRail(x: Int): Boolean = if (rail.left == 0) x in rail.right until dp(48)
        else x in (width - dp(48)) until rail.left

    private fun inTextMargin(event: MotionEvent): Boolean {
        val x = event.x.toInt() - list.left
        val y = event.y.toInt() - list.top
        val index = list.pointToPosition(x, y)
        if (index == AdapterView.INVALID_POSITION) return true
        val row = list.getChildAt(index - list.firstVisiblePosition) as? CaptionRow ?: return false
        val words = row.words
        val layout = words.layout ?: return false
        val localX = x - row.left - words.left - words.totalPaddingLeft
        val localY = y - row.top - words.top - words.totalPaddingTop
        if (localY !in 0 until layout.height) return true
        val line = layout.getLineForVertical(localY)
        return localX < layout.getLineLeft(line) || localX >= layout.getLineRight(line)
    }
}
