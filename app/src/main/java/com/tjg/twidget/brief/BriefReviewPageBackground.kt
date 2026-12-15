package com.tjg.twidget.brief

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.tjg.twidget.R
import com.tjg.twidget.ui.FoldablePopOverActivity

/** Keep the list and the review on the same time-of-day mesh and clock as the Brief. */
internal object BriefReviewPageBackground {
    private const val FROM_BRIEF = "review_from_brief"
    private const val SETTLE_MS = 650f

    fun fromBrief(activity: Activity) = activity.intent.getBooleanExtra(FROM_BRIEF, false)

    fun inherit(source: Context, destination: Intent): Intent {
        if (source !is Activity) return destination
        if (source is TwidgetBriefActivity || source is BriefReviewListActivity) {
            destination.putExtra(FROM_BRIEF, true)
            source.intent.getStringExtra(BriefBackdropDebug.EXTRA_THEME)?.let {
                destination.putExtra(BriefBackdropDebug.EXTRA_THEME, it)
            }
        }
        return destination
    }

    fun install(activity: FoldablePopOverActivity, root: View, detail: Boolean = true, restored: Boolean = false) {
        val fromBrief = fromBrief(activity)
        val popOver = activity.intent.getBooleanExtra(FoldablePopOverActivity.EXTRA_POPOVER, false)
        if (fromBrief && !popOver && Build.VERSION.SDK_INT >= 34) {
            // Keep the review opaque so the tweet never shows through its own detail page.
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, R.anim.brief_review_enter, 0)
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, R.anim.brief_review_exit)
        }
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            private var key: Triple<BriefBlueTheme, Boolean, Float>? = null
            private var material: BriefBlueBackground? = null
            private var progress = if (detail && fromBrief && !restored) 0f else 1f
            private var animator: ValueAnimator? = null
            private val handler = Handler(Looper.getMainLooper())
            private val tick = object : Runnable {
                override fun run() { apply(); handler.postDelayed(this, 60_000L) }
            }

            private fun apply() {
                val night = root.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                val theme = if (fromBrief || !detail) BriefBackdropDebug.theme(activity) else BriefBlueTheme.current()
                val next = Triple(theme, night, root.resources.displayMetrics.density)
                if (next != key) {
                    key = next
                    material = BriefBlueBackground(theme, night, subdued = detail, density = next.third)
                    root.background = material
                }
                material?.setEntranceProgress(progress)
                material?.setMotionProgress(BriefBlueBackground.motionPhase())
            }

            override fun onCreate(owner: LifecycleOwner) = apply()

            override fun onResume(owner: LifecycleOwner) {
                val enabled = ValueAnimator.areAnimatorsEnabled()
                if (!enabled) progress = 1f
                apply()
                handler.postDelayed(tick, 60_000L)
                if (!enabled) return
                var previous = 0L
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = BriefBlueBackground.MOTION_PERIOD_MS
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = android.view.animation.LinearInterpolator()
                    addUpdateListener {
                        if (progress < 1f) {
                            val now = it.currentPlayTime
                            progress = (progress + (now - previous).coerceIn(0L, 32L) / SETTLE_MS).coerceAtMost(1f)
                            previous = now
                            material?.setEntranceProgress(progress)
                        }
                        material?.setMotionProgress(BriefBlueBackground.motionPhase())
                    }
                    start()
                }
            }
            override fun onPause(owner: LifecycleOwner) {
                animator?.cancel()
                animator = null
                handler.removeCallbacks(tick)
            }
        })
    }
}
