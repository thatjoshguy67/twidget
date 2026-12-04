package com.tjg.twidget.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.widget.SeslSeekBar
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.color.MaterialColors
import com.tjg.twidget.R
import com.tjg.twidget.ui.HapticEngine
import com.tjg.twidget.ui.HapticInteraction
import com.tjg.twidget.ui.SliderHapticState
import com.tjg.twidget.ui.TwidgetHaptics
import com.tjg.twidget.ui.springHapticScale
import kotlin.math.hypot
import kotlin.math.roundToInt

internal class HapticsDemoPreference(
    context: Context,
    createControl: (Context) -> View,
) : Preference(context) {
    private val controlFactory = createControl
    init {
        layoutResource = R.layout.preference_haptics_demo
        isSelectable = false
        isPersistent = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val container = holder.findViewById(R.id.haptics_demo_content) as FrameLayout
        container.removeAllViews()
        container.addView(controlFactory(container.context))
    }
}

internal fun hapticsDemoSlider(context: Context, label: CharSequence, continuous: Boolean): SeslSeekBar =
    SeslSeekBar(context).apply {
        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, context.dp(48))
        contentDescription = label
        max = if (continuous) 1_000 else 10
        progress = max / 2
        val haptics = SliderHapticState(
            continuous = continuous,
            tick = { TwidgetHaptics.playToken(this, HapticInteraction.DRAG_THRESHOLD, ignoreFeedbackLevel = true) },
            texture = { scale -> TwidgetHaptics.dynamicTexture(this, scale, preview = true) },
        )
        haptics.reset(progress.toFloat() / max)
        setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                val fraction = progress.toFloat() / seekBar.max
                if (fromUser) haptics.update(fraction) else haptics.reset(fraction)
            }

            override fun onStartTrackingTouch(seekBar: SeslSeekBar) {
                haptics.reset(seekBar.progress.toFloat() / seekBar.max)
            }

            override fun onStopTrackingTouch(seekBar: SeslSeekBar) {
                HapticEngine.discardPendingDynamicFeedback()
            }
        })
    }

/** A two-dimensional drag handle that tests the very same texture backend as the sliders. */
internal class HapticsSpringDemo(context: Context) : FrameLayout(context) {
    private val handle = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            color = ColorStateList.valueOf(MaterialColors.getColor(this@HapticsSpringDemo, androidx.appcompat.R.attr.colorPrimary))
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val springX = SpringAnimation(handle, DynamicAnimation.TRANSLATION_X, 0f).apply {
        spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
    }
    private val springY = SpringAnimation(handle, DynamicAnimation.TRANSLATION_Y, 0f).apply {
        spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
    }
    private var tracker: VelocityTracker? = null
    private var pointer = MotionEvent.INVALID_POINTER_ID
    private var touchOffsetX = 0f
    private var touchOffsetY = 0f

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, context.dp(144))
        background = GradientDrawable().apply {
            cornerRadius = context.dp(16).toFloat()
            color = ColorStateList.valueOf(
                MaterialColors.getColor(this@HapticsSpringDemo, com.google.android.material.R.attr.colorSurfaceVariant, Color.TRANSPARENT),
            )
        }
        addView(handle, LayoutParams(context.dp(44), context.dp(44), Gravity.CENTER))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val x = event.x - width / 2f - handle.translationX
            val y = event.y - height / 2f - handle.translationY
            if (hypot(x, y) > handle.width / 2f) return false
            springX.cancel()
            springY.cancel()
            touchOffsetX = x
            touchOffsetY = y
            pointer = event.getPointerId(0)
            tracker = VelocityTracker.obtain().apply { addMovement(event) }
            parent.requestDisallowInterceptTouchEvent(true)
            return true
        }
        val velocityTracker = tracker ?: return false
        if (event.actionMasked == MotionEvent.ACTION_MOVE) {
            val index = event.findPointerIndex(pointer)
            if (index < 0) return true
            val maxX = (width - handle.width).coerceAtLeast(0) / 2f
            val maxY = (height - handle.height).coerceAtLeast(0) / 2f
            handle.translationX = (event.getX(index) - width / 2f - touchOffsetX).coerceIn(-maxX, maxX)
            handle.translationY = (event.getY(index) - height / 2f - touchOffsetY).coerceIn(-maxY, maxY)
            velocityTracker.addMovement(event)
            velocityTracker.computeCurrentVelocity(1000)
            val density = resources.displayMetrics.density
            val distance = hypot(handle.translationX, handle.translationY) / density
            val speed = hypot(velocityTracker.getXVelocity(pointer), velocityTracker.getYVelocity(pointer)) / density
            TwidgetHaptics.dynamicTexture(this, springHapticScale(distance, speed), preview = true)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL ||
            (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.getPointerId(event.actionIndex) == pointer)
        ) {
            finishDrag()
            springX.start()
            springY.start()
        }
        return true
    }

    override fun onDetachedFromWindow() {
        finishDrag()
        springX.cancel()
        springY.cancel()
        super.onDetachedFromWindow()
    }

    private fun finishDrag() {
        if (tracker == null) return
        tracker?.recycle()
        tracker = null
        pointer = MotionEvent.INVALID_POINTER_ID
        parent?.requestDisallowInterceptTouchEvent(false)
        HapticEngine.discardPendingDynamicFeedback()
    }
}

private fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
