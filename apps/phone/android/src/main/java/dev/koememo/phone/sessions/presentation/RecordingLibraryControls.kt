package dev.koememo.phone.sessions.presentation

import android.app.Activity
import android.content.Context
import android.view.View
import android.view.MenuItem
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.SearchView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.RadioButton
import android.widget.RadioGroup
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.presentation.roundedSurface
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp

internal fun AppCompatActivity.librarySearchAction(
    toolbar: MaterialToolbar, search: SearchView, sync: MenuItem, restoreExpanded: Boolean,
): MenuItem {
    val container = FrameLayout(this).apply { addView(search) }
    val action = toolbar.menu.add(0, View.generateViewId(), 0, R.string.find_session).apply {
        setIcon(R.drawable.ic_search_recordings)
        actionView = container
        setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW)
    }
    val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { action.collapseActionView() }
    }
    onBackPressedDispatcher.addCallback(this, back)
    var restoring = restoreExpanded
    action.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
        override fun onMenuItemActionExpand(item: MenuItem): Boolean {
            back.isEnabled = true
            sync.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            if (!restoring) search.post {
                if (item.isActionViewExpanded && search.requestFocus()) {
                    getSystemService(InputMethodManager::class.java).showSoftInput(search.findFocus(), InputMethodManager.SHOW_IMPLICIT)
                }
            }
            return true
        }
        override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
            back.isEnabled = false
            sync.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            search.clearFocus()
            search.setQuery("", false)
            return true
        }
    })
    if (restoreExpanded) action.expandActionView()
    restoring = false
    return action
}

internal fun Context.sourceFilters(selected: SessionSource, choose: (SessionSource) -> Unit) = RadioGroup(this).apply {
    orientation = RadioGroup.HORIZONTAL
    for (option in SessionSource.entries) {
        val segment = RadioButton(context).apply {
            id = View.generateViewId()
            tag = option
            buttonDrawable = null
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setTextAppearance(R.style.KoeTitle)
            val checked = intArrayOf(android.R.attr.state_checked)
            setTextColor(ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(
                MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary),
                MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant)
            )))
            setText(option.label)
            val indicator = roundedSurface(androidx.appcompat.R.attr.colorPrimary, 2)
            val selectedSurface = android.graphics.drawable.LayerDrawable(arrayOf(indicator)).apply {
                setLayerSize(0, dp(28), dp(3))
                setLayerGravity(0, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                setLayerInsetBottom(0, dp(4))
            }
            val shape = StateListDrawable().apply {
                addState(checked, selectedSurface)
                addState(intArrayOf(), GradientDrawable().apply { setColor(Color.TRANSPARENT) })
            }
            val ripple = MaterialColors.getColor(this, android.R.attr.colorControlHighlight)
            background = RippleDrawable(ColorStateList.valueOf(ripple), shape, roundedSurface(MaterialR.attr.colorSurface, 12))
            setPadding(dp(6), 0, dp(6), 0)
        }
        addView(segment, RadioGroup.LayoutParams(0, -2, 1f))
        if (option == selected) check(segment.id)
    }
    setOnCheckedChangeListener { group, id ->
        group.findViewById<RadioButton>(id)?.let { choose(it.tag as SessionSource) }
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
