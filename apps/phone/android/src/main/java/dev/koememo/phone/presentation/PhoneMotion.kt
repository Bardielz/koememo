package dev.koememo.phone.presentation

import android.animation.ValueAnimator
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.animation.PathInterpolator

internal const val SWITCH_MILLIS = 180L
internal val switchCurve = PathInterpolator(0.2f, 0f, 0f, 1f)

internal fun View.canAnimateSwitch() = isAttachedToWindow && isLaidOut && isShown &&
    !context.look.reduced && ValueAnimator.areAnimatorsEnabled() &&
    !context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled

/** Commit the destination first. A second gesture can immediately replace this motion. */
internal fun View.revealSwitch(offsetX: Float = 0f, offsetY: Float = 0f) {
    animate().cancel()
    if (!canAnimateSwitch()) {
        alpha = 1f
        translationX = 0f
        translationY = 0f
        return
    }
    alpha = 0.64f
    translationX = offsetX
    translationY = offsetY
    animate().alpha(1f).translationX(0f).translationY(0f)
        .setDuration(if (context.colorStyle) 240L else SWITCH_MILLIS).setInterpolator(switchCurve).start()
}
