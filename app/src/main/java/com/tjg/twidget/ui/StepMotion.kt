package com.tjg.twidget.ui

import android.animation.ValueAnimator
import android.transition.Fade
import android.transition.TransitionManager
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator

/** Only the page changes. The footer remains interactive throughout. */
internal fun switchStep(pages: List<View>, target: View, animate: Boolean, back: Boolean) {
    val parent = target.parent as ViewGroup
    val outgoing = pages.firstOrNull { it.visibility == View.VISIBLE }
    if (target === outgoing) return
    TransitionManager.endTransitions(parent)
    val motion = animate && parent.isLaidOut && ValueAnimator.areAnimatorsEnabled()
    if (motion && outgoing != null) {
        TransitionManager.beginDelayedTransition(parent, Fade(Fade.OUT).addTarget(outgoing).setDuration(90))
    }
    pages.forEach {
        it.animate().cancel()
        it.visibility = if (it === target) View.VISIBLE else View.GONE
    }
    target.alpha = if (motion) 0f else 1f
    target.translationY = if (motion && !back) 10f * target.resources.displayMetrics.density else 0f
    if (motion) target.animate().alpha(1f).translationY(0f).setDuration(220)
        .setInterpolator(DecelerateInterpolator()).start()
}
