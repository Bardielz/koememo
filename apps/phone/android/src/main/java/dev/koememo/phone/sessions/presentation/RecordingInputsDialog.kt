package dev.koememo.phone.sessions.presentation

import dev.koememo.phone.recording.infrastructure.label
import android.content.Context
import android.widget.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.recording.infrastructure.RecordingInputs

internal fun Context.chooseRecordingInputs(inputs: RecordingInputs, saved: () -> Unit) {
    val mics = inputs.local()
    var watches = inputs.watches.toList()
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), 0)
    }
    val local = CheckBox(this).apply {
        setText(R.string.phone_input)
        isEnabled = mics.isNotEmpty()
        isChecked = inputs.microphone(mics) != null
    }
    panel.addView(local)
    fun selector(labels: List<String>, selected: Int) = Spinner(this).apply {
        adapter = ArrayAdapter(this@chooseRecordingInputs, android.R.layout.simple_spinner_dropdown_item, labels)
        if (labels.isNotEmpty()) setSelection(selected.coerceAtLeast(0))
        panel.addView(this)
        visibility = if (labels.size > 1) android.view.View.VISIBLE else android.view.View.GONE
    }
    val mic = selector(mics.map { it.label(this) }, mics.indexOf(inputs.microphone(mics)))
    mic.contentDescription = getString(R.string.record_mic)
    val remote = CheckBox(this).apply {
        text = watches.singleOrNull()?.second ?: getString(if (watches.isEmpty()) R.string.watch_unavailable else R.string.watch_input)
        isEnabled = watches.isNotEmpty()
        isChecked = inputs.watch != null
    }
    panel.addView(remote)
    val node = selector(watches.map { it.second }, watches.indexOfFirst { it.first == inputs.watch })
    node.contentDescription = getString(R.string.watch_input)
    val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.record_inputs).setView(panel)
        .setPositiveButton(android.R.string.ok, null).setNegativeButton(android.R.string.cancel, null).create()
    dialog.setOnShowListener {
        val ok = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
        fun update() {
            ok.isEnabled = local.isChecked || remote.isChecked
            mic.isEnabled = local.isChecked
            node.isEnabled = remote.isChecked
        }
        local.setOnCheckedChangeListener { _, _ -> update() }
        remote.setOnCheckedChangeListener { _, _ -> update() }
        inputs.onWatchListChanged = {
            val selected = watches.getOrNull(node.selectedItemPosition)?.first
            val checked = remote.isChecked
            watches = inputs.watches.toList()
            remote.text = watches.singleOrNull()?.second ?: getString(if (watches.isEmpty()) R.string.watch_unavailable else R.string.watch_input)
            remote.isEnabled = watches.isNotEmpty()
            node.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, watches.map { it.second })
            val index = watches.indexOfFirst { it.first == (selected ?: inputs.watch) }
            if (watches.isNotEmpty()) node.setSelection(index.coerceAtLeast(0))
            remote.isChecked = index >= 0 && (checked || selected == null && inputs.watch != null)
            node.visibility = if (watches.size > 1) android.view.View.VISIBLE else android.view.View.GONE
            update()
        }
        update()
        ok.setOnClickListener {
            inputs.save(mics.getOrNull(mic.selectedItemPosition)?.takeIf { local.isChecked },
                watches.getOrNull(node.selectedItemPosition)?.first?.takeIf { remote.isChecked })
            saved()
            dialog.dismiss()
        }
    }
    dialog.setOnDismissListener { inputs.onWatchListChanged = null }
    dialog.show()
}
