package dev.koememo.phone.presentation

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import com.google.android.material.color.MaterialColors
import android.view.MenuItem
import android.view.View
import com.google.android.material.appbar.MaterialToolbar
import dev.koememo.phone.R

internal fun Activity.navigationBar(heading: String, back: Boolean): MaterialToolbar = MaterialToolbar(this).apply {
    setTitleTextAppearance(context, R.style.KoeHeading)
    setSubtitleTextAppearance(context, R.style.KoeMeta)
    title = heading
    if (back) {
        setNavigationIcon(R.drawable.ic_back)
        navigationContentDescription = context.getString(R.string.go_back)
        setNavigationOnClickListener { finish() }
    }
}

internal fun MaterialToolbar.action(label: String, visibleOnBar: Boolean = false, run: () -> Unit): MenuItem =
    menu.add(label).apply {
        if (visibleOnBar) setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        setOnMenuItemClickListener { run(); true }
    }

internal fun View.dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

internal fun View.roundedSurface(colorAttr: Int, radiusDp: Int) = GradientDrawable().apply {
    cornerRadius = dp(radiusDp).toFloat()
    setColor(MaterialColors.getColor(this@roundedSurface, colorAttr))
}
