package com.tjg.twidget.ui

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.TextView
import com.tjg.twidget.R

/** One owner for both halves of a message change, including cancellation mid-swap. */
internal class BriefLoadingStatus private constructor(private val label: TextView) :
    Runnable, View.OnAttachStateChangeListener {
    private val messages = listOf(R.string.brief_loading_status_analyzing,
        R.string.brief_loading_status_insights, R.string.brief_loading_status_preparing)
        .map(label.context::getString)
    private var index = 0
    private var swap: ValueAnimator? = null

    override fun run() {
        if (!label.isAttachedToWindow) return
        swap?.cancel()
        index = (index + 1) % messages.size
        val next = messages[index]
        if (!ValueAnimator.areAnimatorsEnabled()) {
            label.alpha = 1f
            label.translationY = 0f
            label.text = next
        } else {
            val offset = label.resources.displayMetrics.density * 5f
            var changed = false
            swap = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260L
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val t = it.animatedFraction
                    if (t < .4f) {
                        label.alpha = 1f - t / .4f
                        label.translationY = -offset * (t / .4f)
                    } else {
                        if (!changed) {
                            label.text = next
                            changed = true
                        }
                        val remaining = (1f - t) / .6f
                        label.alpha = 1f - remaining * remaining
                        label.translationY = offset * remaining * remaining
                    }
                }
                start()
            }
        }
        label.postDelayed(this, 2400L)
    }

    override fun onViewAttachedToWindow(v: View) {
        label.postDelayed(this, 2400L)
    }

    override fun onViewDetachedFromWindow(v: View) {
        label.removeCallbacks(this)
        swap?.cancel()
        label.alpha = 1f
        label.translationY = 0f
    }

    companion object {
        fun start(label: TextView) {
            if (label.getTag(R.id.brief_dashboard_status) is BriefLoadingStatus) return
            stop(label)
            val rotation = BriefLoadingStatus(label)
            (label as? ShrinkWrapTextView)?.candidateTexts = rotation.messages
            label.text = rotation.messages.first()
            label.setTag(R.id.brief_dashboard_status, rotation)
            label.addOnAttachStateChangeListener(rotation)
            if (label.isAttachedToWindow) rotation.onViewAttachedToWindow(label)
        }

        fun stop(label: TextView, settle: Boolean = true) {
            val rotation = label.getTag(R.id.brief_dashboard_status) as? BriefLoadingStatus
            if (rotation != null) {
                label.removeCallbacks(rotation)
                label.removeOnAttachStateChangeListener(rotation)
                rotation.swap?.cancel()
                label.setTag(R.id.brief_dashboard_status, null)
            }
            label.animate().cancel()
            if (settle) {
                label.alpha = 1f
                label.translationY = 0f
            }
        }
    }
}
