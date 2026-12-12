package com.tjg.twidget.settings

import android.content.Context
import androidx.appcompat.widget.SeslProgressBar
import androidx.appcompat.widget.SeslSeekBar
import androidx.core.view.ViewCompat
import androidx.preference.PreferenceViewHolder
import androidx.preference.SeekBarPreference
import com.tjg.twidget.R
import com.tjg.twidget.ui.HapticFeedbackLevel
import com.tjg.twidget.ui.TwidgetHaptics

internal class HapticsIntensityPreference(context: Context) : SeekBarPreference(context) {
    private var cancelPreview: (() -> Unit)? = null

    init {
        key = "settings_haptics_level"
        isPersistent = false
        setTitle(R.string.settings_haptics_level)
        widgetLayoutResource = R.layout.preference_haptics_icon
        isSingleLineTitle = false
        max = HapticFeedbackLevel.entries.lastIndex
        seekBarIncrement = 1
        updatesContinuously = true
        value = TwidgetHaptics.feedbackLevel(context).ordinal
        showSeekBarValue = false

        setOnPreferenceChangeListener { _, next ->
            val level = HapticFeedbackLevel.entries[next as Int]
            TwidgetHaptics.setFeedbackLevel(context, level)
            describe(level)
            preview(level)
            true
        }
        setOnSeekBarPreferenceChangeListener(object : OnSeekBarPreferenceChangeListener {
            private var changed = false

            override fun onStartTrackingTouch(seekBar: SeslSeekBar) {
                changed = false
            }

            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) changed = true
            }

            override fun onStopTrackingTouch(seekBar: SeslSeekBar) {
                // Tapping the current position replays it without repeating the last step of a drag.
                if (!changed) preview(HapticFeedbackLevel.entries[value])
            }
        })
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val slider = seekBar ?: return
        slider.setMode(SeslProgressBar.MODE_LEVEL_BAR)
        slider.layoutParams = slider.layoutParams.apply { height = (48 * context.resources.displayMetrics.density).toInt() }
        slider.contentDescription = title
        // Suppress the uniform SESL tick only on this control. The sample uses Android's touch usage.
        slider.isHapticFeedbackEnabled = false
        describe(HapticFeedbackLevel.entries[value])
    }

    private fun describe(level: HapticFeedbackLevel) {
        val label = when (level) {
            HapticFeedbackLevel.OFF -> R.string.settings_haptics_off
            HapticFeedbackLevel.MINIMAL -> R.string.settings_haptics_minimal
            HapticFeedbackLevel.SYSTEM -> R.string.settings_haptics_system
            HapticFeedbackLevel.EXPRESSIVE -> R.string.settings_haptics_expressive
        }
        seekBar?.let { ViewCompat.setStateDescription(it, context.getString(label)) }
    }

    private fun preview(level: HapticFeedbackLevel) {
        cancelPreview?.invoke()
        cancelPreview = TwidgetHaptics.previewIntensity(context, level)
    }

    override fun onDetached() {
        cancelPreview?.invoke()
        cancelPreview = null
        super.onDetached()
    }
}
