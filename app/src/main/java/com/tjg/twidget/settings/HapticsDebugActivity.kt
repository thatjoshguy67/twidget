package com.tjg.twidget.settings

import android.os.Bundle
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import com.tjg.twidget.R
import com.tjg.twidget.ui.ExpressiveHaptics
import com.tjg.twidget.ui.FoldablePopOverActivity
import com.tjg.twidget.ui.HapticEngine
import com.tjg.twidget.ui.HapticFeedbackLevel
import com.tjg.twidget.ui.HapticInteraction
import com.tjg.twidget.ui.HapticPatternRepository
import com.tjg.twidget.ui.InsetPreferenceFragment
import com.tjg.twidget.ui.TwidgetHaptics
import dev.oneuiproject.oneui.layout.ToolbarLayout

class HapticsDebugActivity : FoldablePopOverActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preference_screen)
        applyPreferenceScreenInsets(findViewById(R.id.preference_toolbar_layout))
        findViewById<ToolbarLayout>(R.id.preference_toolbar_layout).apply {
            setTitle(getString(R.string.debug_haptics_title))
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        if (savedInstanceState == null) supportFragmentManager.beginTransaction()
            .replace(R.id.preference_fragment_container, HapticsDebugPreferenceFragment()).commit()
    }
}

class HapticsDebugPreferenceFragment : InsetPreferenceFragment() {
    private var cancelPlayback: (() -> Unit)? = null
    private var pendingPop: Runnable? = null
    private var playbackView: View? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val context = requireContext()
        val screen = preferenceManager.createPreferenceScreen(context)
        screen.addPreference(Preference(context).apply {
            key = "haptics_backend_info"
            title = getString(R.string.debug_haptics_title)
            summary = TwidgetHaptics.activeTierLabel(context)
            isPersistent = false
            isSelectable = false
        })
        screen.addPreference(SwitchPreferenceCompat(context).apply {
            key = "haptics_force_waveforms"
            title = getString(R.string.debug_haptics_force_waveforms)
            summary = getString(R.string.debug_haptics_force_waveforms_summary)
            isPersistent = false
            isChecked = TwidgetHaptics.forceWaveforms(context)
            setOnPreferenceChangeListener { _, value ->
                stopPlayback()
                TwidgetHaptics.setForceWaveforms(context, value as Boolean)
                updatePrimitiveAvailability()
                true
            }
        })
        screen.addPreference(PreferenceCategory(context).apply { setTitle(R.string.debug_haptics_dynamic) })
        screen.addPreference(HapticsDemoPreference(context) { controlContext ->
            hapticsDemoSlider(controlContext, getText(R.string.debug_haptics_slider_continuous), continuous = true)
        }.apply {
            key = "haptics_continuous_slider"
            setTitle(R.string.debug_haptics_slider_continuous)
            setSummary(R.string.debug_haptics_slider_continuous_summary)
        })
        screen.addPreference(HapticsDemoPreference(context) { controlContext ->
            hapticsDemoSlider(controlContext, getText(R.string.debug_haptics_slider_stepped), continuous = false)
        }.apply {
            key = "haptics_stepped_slider"
            setTitle(R.string.debug_haptics_slider_stepped)
            setSummary(R.string.debug_haptics_slider_stepped_summary)
        })
        screen.addPreference(HapticsDemoPreference(context, ::HapticsSpringDemo).apply {
            key = "haptics_spring_demo"
            setTitle(R.string.debug_haptics_spring)
            setSummary(R.string.debug_haptics_spring_summary)
        })
        screen.addPreference(PreferenceCategory(context).apply { title = getString(R.string.debug_haptics_actions) })
        fun action(
            key: String,
            titleText: CharSequence,
            supported: Boolean = true,
            summaryText: CharSequence? = null,
            play: (View) -> Unit,
        ) {
            screen.addPreference(Preference(context).apply {
                this.key = key
                title = titleText
                isPersistent = false
                isEnabled = supported
                summary = if (!supported) getString(R.string.debug_haptics_unsupported) else summaryText
                setOnPreferenceClickListener {
                    stopPlayback()
                    view?.let { target ->
                        playbackView = target
                        play(target)
                    }
                    true
                }
            })
        }
        fun action(key: String, titleRes: Int, supported: Boolean = true, summaryText: CharSequence? = null, play: (View) -> Unit) =
            action(key, getString(titleRes), supported, summaryText, play)

        action("haptics_hold", R.string.debug_haptics_hold) { target ->
            cancelPlayback = TwidgetHaptics.startHoldRamp(target, 350L)
            pendingPop = Runnable {
                cancelPlayback?.invoke()
                cancelPlayback = null
                pendingPop = null
                TwidgetHaptics.editModePop(target, entering = true)
            }.also { target.postDelayed(it, 350L) }
        }
        val level = TwidgetHaptics.feedbackLevel(context)
        val expressive = level == HapticFeedbackLevel.EXPRESSIVE
        action("haptics_enter", R.string.debug_haptics_enter, summaryText =
            if (expressive) HapticPatternRepository.patternSummary(ExpressiveHaptics.lift, level)
            else HapticPatternRepository.patternSummary(HapticInteraction.EDIT_ENTER)) {
            TwidgetHaptics.editModePop(it, entering = true)
        }
        action("haptics_exit", R.string.debug_haptics_exit, summaryText =
            if (expressive) HapticPatternRepository.patternSummary(ExpressiveHaptics.settle, level)
            else HapticPatternRepository.patternSummary(HapticInteraction.EDIT_EXIT)) {
            TwidgetHaptics.editModePop(it, entering = false)
        }
        action("haptics_drag_hold", R.string.debug_haptics_drag_hold, summaryText = HapticPatternRepository.patternSummary(HapticInteraction.DRAG_CONTINUOUS)) {
            TwidgetHaptics.playToken(it, HapticInteraction.DRAG_CONTINUOUS, ignoreFeedbackLevel = true)
        }

        if (!expressive) screen.addPreference(PreferenceCategory(context).apply { setTitle(R.string.debug_haptics_platform) })
        action("haptics_long_press", R.string.debug_haptics_long_press) {
            TwidgetHaptics.longPress(it)
        }
        action("haptics_drag_pickup", R.string.debug_haptics_drag_pickup) {
            TwidgetHaptics.dragPickup(it)
        }
        action("haptics_selection", R.string.debug_haptics_selection) {
            TwidgetHaptics.selection(it)
        }
        action("haptics_confirm", R.string.debug_haptics_confirm) {
            TwidgetHaptics.confirm(it)
        }
        action("haptics_reject", R.string.debug_haptics_reject) {
            TwidgetHaptics.reject(it)
        }
        action("haptics_refresh", R.string.debug_haptics_refresh) {
            TwidgetHaptics.refresh(it)
        }

        // MSDL semantic interaction tokens (calibrated after AOSP MSDL / Inware).
        screen.addPreference(PreferenceCategory(context).apply { setTitle(R.string.debug_haptics_msdl_tokens) })
        listOf(
            HapticInteraction.TAP_LOW to "Tap (low)",
            HapticInteraction.TAP to "Tap (medium)",
            HapticInteraction.TAP_HIGH to "Tap (high)",
            HapticInteraction.DOUBLE_TAP to "Double tap",
            HapticInteraction.TOGGLE_ON to "Toggle on",
            HapticInteraction.TOGGLE_OFF to "Toggle off",
            HapticInteraction.LONG_PRESS to getString(R.string.debug_haptics_long_press),
            HapticInteraction.DRAG_THRESHOLD to getString(R.string.debug_haptics_drag_pickup),
            HapticInteraction.DRAG_DISCRETE to getString(R.string.debug_haptics_selection),
            HapticInteraction.CONFIRM to getString(R.string.debug_haptics_confirm),
            HapticInteraction.REJECT to getString(R.string.debug_haptics_reject),
            HapticInteraction.FAILURE_HIGH to "Failure (high)",
            HapticInteraction.ALERT_LOW to "Alert (low)",
            HapticInteraction.ALERT to "Alert (medium)",
            HapticInteraction.ALERT_HIGH to "Alert (high)",
            HapticInteraction.QUICK_RISE to "Quick rise",
            HapticInteraction.NAVIGATION_TICK to "Navigation tick",
        ).forEach { (token, label) ->
            action(
                key = "haptics_msdl_${token.name.lowercase()}",
                titleText = label,
                summaryText = HapticPatternRepository.patternSummary(token),
            ) { target ->
                TwidgetHaptics.playToken(target, token, ignoreFeedbackLevel = true)
            }
        }

        screen.addPreference(PreferenceCategory(context).apply { title = getString(R.string.debug_haptics_primitives) })
        // Numeric IDs allow older platforms to display the complete list without accessing newer APIs.
        listOf(
            HapticPatternRepository.PRIMITIVE_LOW_TICK to R.string.debug_haptics_low_tick,
            HapticPatternRepository.PRIMITIVE_TICK to R.string.debug_haptics_tick,
            HapticPatternRepository.PRIMITIVE_CLICK to R.string.debug_haptics_click,
            HapticPatternRepository.PRIMITIVE_SLOW_RISE to R.string.debug_haptics_slow_rise,
            HapticPatternRepository.PRIMITIVE_QUICK_RISE to R.string.debug_haptics_quick_rise,
            HapticPatternRepository.PRIMITIVE_QUICK_FALL to R.string.debug_haptics_quick_fall,
            HapticPatternRepository.PRIMITIVE_THUD to R.string.debug_haptics_thud,
            HapticPatternRepository.PRIMITIVE_SPIN to R.string.debug_haptics_spin,
        ).forEach { (primitive, title) ->
            val target = requireActivity().findViewById<View>(R.id.preference_fragment_container)
            val supported = TwidgetHaptics.canPreviewPrimitive(target, primitive)
            action(
                key = "haptics_primitive_$primitive",
                titleRes = title,
                supported = supported,
                summaryText = TwidgetHaptics.primitivePreviewSummary(context, primitive),
            ) {
                cancelPlayback = TwidgetHaptics.previewPrimitive(it, primitive, preview = true)
            }
        }
        action("haptics_stop", R.string.debug_haptics_stop) { }
        screen.addBottomInset()
        preferenceScreen = screen
    }

    override fun onResume() {
        super.onResume()
        updatePrimitiveAvailability()
    }

    private fun updatePrimitiveAvailability() {
        val context = requireContext()
        val target = requireActivity().findViewById<View>(R.id.preference_fragment_container)
        findPreference<Preference>("haptics_backend_info")?.summary = TwidgetHaptics.activeTierLabel(context)
        for (primitive in 1..8) {
            findPreference<Preference>("haptics_primitive_$primitive")?.apply {
                isEnabled = TwidgetHaptics.canPreviewPrimitive(target, primitive)
                summary = if (isEnabled) TwidgetHaptics.primitivePreviewSummary(context, primitive)
                else getString(R.string.debug_haptics_unsupported)
            }
        }
    }

    override fun onStop() {
        stopPlayback()
        super.onStop()
    }

    private fun stopPlayback() {
        HapticEngine.discardPendingDynamicFeedback()
        pendingPop?.let { playbackView?.removeCallbacks(it) }
        pendingPop = null
        cancelPlayback?.invoke()
        cancelPlayback = null
        playbackView = null
    }
}
