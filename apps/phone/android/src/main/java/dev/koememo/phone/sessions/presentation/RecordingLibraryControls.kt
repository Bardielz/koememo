package dev.koememo.phone.sessions.presentation

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp

internal fun Context.sourceFilters(selected: SessionSource, choose: (SessionSource) -> Unit) = ChipGroup(this).apply {
    isSingleSelection = true
    isSelectionRequired = true
    setPaddingRelative(dp(16), 0, dp(16), 0)
    for (option in SessionSource.entries) addView(Chip(context).apply {
        id = View.generateViewId()
        tag = option
        setText(option.label)
        isCheckable = true
        isChecked = option == selected
    })
    setOnCheckedStateChangeListener { group, ids ->
        val checked = ids.firstOrNull() ?: return@setOnCheckedStateChangeListener
        choose(group.findViewById<Chip>(checked).tag as SessionSource)
    }
}

internal fun Activity.editRecordingName(current: String?, save: (String) -> Unit) {
    val field = TextInputLayout(this).apply {
        hint = getString(R.string.recording_name)
        helperText = getString(R.string.name_reset_hint)
    }
    val input = TextInputEditText(field.context).apply {
        setSingleLine()
        setText(current.orEmpty())
        setSelectAllOnFocus(true)
    }
    field.addView(input)
    val container = FrameLayout(this).apply {
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(field)
    }
    MaterialAlertDialogBuilder(this).setTitle(R.string.rename_recording).setView(container)
        .setPositiveButton(R.string.save_name) { _, _ ->
            save(input.text.toString())
        }.setNegativeButton(android.R.string.cancel, null).show()
}
