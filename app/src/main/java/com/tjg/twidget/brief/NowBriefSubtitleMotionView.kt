package com.tjg.twidget.brief

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.animation.LinearInterpolator
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils

/** Keep the native text layout intact, including ligatures, joined emoji and bidi runs. */
class NowBriefSubtitleMotionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : AppCompatTextView(context, attrs, defStyleAttr) {
    private var animator: ValueAnimator? = null
    private var profile = BODY
    private var highlight: LinearGradient? = null
    private val bandMatrix = Matrix()
    private var sweep = 1f

    fun prepareNowBriefMotion() = prepare(BODY)
    fun prepareNowBriefTitleMotion(cached: Boolean = false) = prepare(if (cached) CACHED_TITLE else TITLE)
    fun prepareNowBriefOnboardingTitleMotion() = prepare(INTRO_TITLE)

    fun showStaticText(value: String) {
        finishMotion()
        if (text.toString() != value) text = value
    }

    private fun prepare(next: Profile) {
        finishMotion()
        profile = next
        if (text.isNullOrEmpty() || !ValueAnimator.areAnimatorsEnabled()) return
        alpha = 0f
        translationY = resources.displayMetrics.density * 6f
        if (next.sweepMs > 0) {
            val base = currentTextColor
            val blue = if (ColorUtils.calculateLuminance(base) < .5) 0xff064dad.toInt() else 0xff98dcff.toInt()
            highlight = LinearGradient(0f, 0f, 1f, 0f,
                intArrayOf(base, ColorUtils.blendARGB(base, blue, .7f), base), null, Shader.TileMode.CLAMP)
            sweep = 0f
        }
    }

    fun startNowBriefMotion(startDelayMs: Long, onTextReady: (() -> Unit)? = null, onEnd: (() -> Unit)? = null) =
        startMotion(startDelayMs, onTextReady, onEnd, null)

    fun startNowBriefTitleMotion(
        startDelayMs: Long,
        onEnd: (() -> Unit)? = null,
        onRevealCue: ((Long) -> Boolean)? = null,
        onTextReady: (() -> Unit)? = null,
    ) = startMotion(startDelayMs, onTextReady, onEnd, onRevealCue)

    private fun startMotion(
        delay: Long,
        onTextReady: (() -> Unit)?,
        onEnd: (() -> Unit)?,
        onRevealCue: ((Long) -> Boolean)?,
    ) {
        animator?.cancel()
        if (text.isNullOrEmpty() || !ValueAnimator.areAnimatorsEnabled()) {
            finishMotion()
            onTextReady?.invoke()
            onEnd?.invoke()
            return
        }
        val scale = if (Build.VERSION.SDK_INT >= 33) ValueAnimator.getDurationScale() else
            android.provider.Settings.Global.getFloat(context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        var cueSent = false
        var ready = false
        val reveal = profile.revealMs
        val total = maxOf(reveal, profile.sweepMs)
        val motion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = total
            startDelay = delay
            interpolator = LinearInterpolator()
            addUpdateListener {
                val elapsed = it.animatedFraction * total
                val remaining = (1f - elapsed / reveal).coerceAtLeast(0f)
                alpha = 1f - remaining * remaining
                translationY = resources.displayMetrics.density * 6f * remaining * remaining
                sweep = it.animatedFraction
                invalidate()
                if (!cueSent && elapsed < reveal && onRevealCue != null) {
                    cueSent = onRevealCue(((reveal - elapsed) * scale).toLong())
                }
                if (!ready && elapsed >= reveal) {
                    ready = true
                    onTextReady?.invoke()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    settle()
                    if (!ready) onTextReady?.invoke()
                    onEnd?.invoke()
                }
            })
        }
        animator = motion
        motion.start()
    }

    fun finishMotion() {
        animator?.cancel()
        settle()
    }

    private fun settle() {
        highlight = null
        alpha = 1f
        translationY = 0f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        finishMotion()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val band = highlight ?: return super.onDraw(canvas)
        val span = width * .42f
        val progress = if (layoutDirection == LAYOUT_DIRECTION_RTL) 1f - sweep else sweep
        bandMatrix.setScale(span, 1f)
        bandMatrix.postTranslate((width + span) * progress - span, 0f)
        band.setLocalMatrix(bandMatrix)
        val previous = paint.shader
        paint.shader = band
        try {
            super.onDraw(canvas)
        } finally {
            paint.shader = previous
        }
    }

    private data class Profile(val revealMs: Long, val sweepMs: Long = 0)
    private companion object {
        val BODY = Profile(240L)
        val TITLE = Profile(300L, 820L)
        val CACHED_TITLE = Profile(180L)
        val INTRO_TITLE = Profile(280L, 720L)
    }
}
