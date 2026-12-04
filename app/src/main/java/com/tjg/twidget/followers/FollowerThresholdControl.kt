package com.tjg.twidget.followers

import android.content.Context
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatTextView
import androidx.appcompat.widget.SeslSeekBar
import androidx.core.view.ViewCompat
import com.tjg.twidget.R
import com.tjg.twidget.core.AppLocales
import com.tjg.twidget.ui.HapticEngine
import com.tjg.twidget.ui.HapticFeedbackLevel
import com.tjg.twidget.ui.SliderHapticState
import com.tjg.twidget.ui.TwidgetHaptics

/** Dialog-local draft; moving the slider never changes the list until OK. */
internal class FollowerThresholdControl(
    context: Context,
    followers: List<RankedTopFollower>,
    query: String,
    initial: Long,
) : LinearLayout(context) {
    var minimum = initial.coerceAtLeast(0); private set
    private val scale = FollowerThresholdScale(followers.map { it.follower.followers }, minimum)
    private val matchingCounts = TopFollowersBrowserPolicy.filter(followers, query).map { it.follower.followers }.sorted()
    private val total = followers.size
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private val valueLabel = AppCompatTextView(context)
    private val resultLabel = AppCompatTextView(context)
    private val segments = FollowerSegmentedSlider(context, scale)
    private val slider = segments.seekBar
    private val sliderHaptics = SliderHapticState(
        continuous = true,
        bookendFraction = 0f,
        tick = { TwidgetHaptics.selection(slider) },
        texture = { scale -> TwidgetHaptics.dynamicTexture(slider, scale) },
    )
    private var settingValue = false

    init {
        orientation = VERTICAL
        clipChildren = false
        addFilterSectionTitle(R.string.floating_min_followers)
        addView(valueLabel.apply {
            id = R.id.follower_min_value
            setTextAppearance(androidx.appcompat.R.style.TextAppearance_AppCompat_Title)
        })
        slider.apply {
            id = R.id.follower_min_slider
            max = scale.maxProgress
            isEnabled = max > 0
            contentDescription = context.getString(R.string.floating_min_followers)
        }
        addView(segments, LayoutParams(-1, dp(48)))
        addView(resultLabel.apply { id = R.id.follower_min_results; setPadding(0, dp(4), 0, dp(8)) })
        slider.setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                if (!settingValue) { minimum = scale.valueAt(progress); updateLabels() }
                if (fromUser && seekBar.max > 0 && TwidgetHaptics.feedbackLevel(context) == HapticFeedbackLevel.EXPRESSIVE) {
                    sliderHaptics.update(progress.toFloat() / seekBar.max)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeslSeekBar) {
                sliderHaptics.reset(seekBar.progress.toFloat() / seekBar.max.coerceAtLeast(1))
            }
            override fun onStopTrackingTouch(seekBar: SeslSeekBar) {
                HapticEngine.discardPendingDynamicFeedback()
                val snapped = scale.snappedPosition(seekBar.progress, segments.snapTolerance())
                if (snapped != seekBar.progress) {
                    seekBar.progress = snapped
                    seekBar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
                sliderHaptics.reset(seekBar.progress.toFloat() / seekBar.max.coerceAtLeast(1))
            }
        })
        select(minimum)
    }

    fun reset() = select(0)
    private fun select(value: Long) {
        minimum = value
        settingValue = true
        slider.progress = scale.position(value)
        sliderHaptics.reset(slider.progress.toFloat() / slider.max.coerceAtLeast(1))
        settingValue = false
        updateLabels()
    }
    private fun label(value: Long) = if (value == 0L) context.getString(R.string.floating_all)
        else java.text.NumberFormat.getIntegerInstance(AppLocales.applicationLocale()).format(value) + "+"

    private fun updateLabels() {
        segments.updatePosition()
        valueLabel.text = label(minimum)
        ViewCompat.setStateDescription(slider, valueLabel.text)
        // Binary search keeps live previews cheap even for large archived lists.
        var low = 0
        var high = matchingCounts.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (matchingCounts[middle] < minimum) low = middle + 1 else high = middle
        }
        resultLabel.text = context.getString(R.string.floating_matching_followers, matchingCounts.size - low, total)
    }
}
