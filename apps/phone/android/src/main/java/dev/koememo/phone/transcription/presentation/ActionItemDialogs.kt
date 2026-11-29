package dev.koememo.phone.transcription.presentation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.transcription.domain.ActionSource
import dev.koememo.phone.transcription.domain.SessionActionItem
import dev.koememo.phone.transcription.domain.sourceTime
import java.text.DateFormat
import java.util.Date

internal class ActionItemDialogs(private val context: Context, private val play: (ActionSource) -> Unit,
                                 private val save: (SessionActionItem) -> Unit) {
    fun show(items: List<SessionActionItem>) {
        val dialog = MaterialAlertDialogBuilder(context).setTitle(R.string.action_items)
            .setNegativeButton(R.string.close, null)
        if (items.isEmpty()) dialog.setMessage(R.string.action_items_empty)
        else dialog.setItems(items.map {
            val label = context.getString(if (it.confirmed) R.string.action_item_confirmed else R.string.action_item_suggested)
            listOf(label, it.owner, it.due).filter { value -> value.isNotBlank() }.joinToString(" · ") + "\n" + it.title
        }.toTypedArray()) { _, i -> edit(items[i]) }
        dialog.show()
    }

    private fun edit(item: SessionActionItem) {
        val s = item.source
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        val stamp = s.wallMs?.let { DateFormat.getTimeInstance().format(Date(it)) } ?: sourceTime(s.offsetMs)
        form.addView(TextView(context).apply { text = listOf(stamp, s.speaker, s.quote).filter { it.isNotBlank() }.joinToString("\n") })
        val replay = MaterialButton(context).apply { setText(R.string.action_item_play) }
        form.addView(replay)
        fun field(label: Int, value: String): EditText {
            val input = EditText(context).apply { id = android.view.View.generateViewId(); setSingleLine(); setText(value) }
            form.addView(TextView(context).apply { setText(label); labelFor = input.id })
            form.addView(input)
            return input
        }
        val title = field(R.string.action_item_task, item.title)
        val owner = field(R.string.action_item_owner, item.owner)
        val due = field(R.string.action_item_due, item.due)
        val calendar = MaterialButton(context).apply { setText(R.string.action_item_calendar) }
        if (item.confirmed) {
            form.addView(calendar)
            calendar.setOnClickListener {
                val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, title.text.toString())
                    .putExtra(CalendarContract.Events.DESCRIPTION,
                        listOf(owner.text.toString(), due.text.toString(), s.quote).filter { it.isNotBlank() }.joinToString("\n"))
                try { context.startActivity(intent) }
                catch (_: ActivityNotFoundException) { Toast.makeText(context, R.string.action_item_no_calendar, Toast.LENGTH_LONG).show() }
            }
        }
        val dialog = MaterialAlertDialogBuilder(context).setTitle(if (item.confirmed) R.string.action_item_confirmed else R.string.action_item_suggested)
            .setView(ScrollView(context).apply { addView(form) })
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(if (item.confirmed) R.string.action_item_remove else R.string.action_item_dismiss) { _, _ -> save(item.copy(dismissed = true)) }
            .setPositiveButton(if (item.confirmed) R.string.action_item_save else R.string.action_item_confirm, null).show()
        replay.setOnClickListener { play(s) }
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = title.text.toString().trim()
            if (value.isEmpty()) title.error = context.getString(R.string.action_item_task)
            else {
                dialog.dismiss()
                save(item.copy(title = value, owner = owner.text.toString().trim(), due = due.text.toString().trim(), confirmed = true))
            }
        }
    }
}
