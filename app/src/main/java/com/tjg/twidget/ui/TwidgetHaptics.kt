package com.tjg.twidget.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition.PRIMITIVE_QUICK_FALL
import android.os.VibrationEffect.Composition.PRIMITIVE_QUICK_RISE
import android.view.View
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import com.tjg.twidget.data.TwidgetStore

/**
 * Semantic haptic entry points backed by [HapticEngine] (4-tier MSDL playback:
 * Android 17 MultisensoryManager → rich primitives → predefined/calibrated waveforms → on/off).
 */
internal object TwidgetHaptics {
    private const val FORCE_WAVEFORMS = "debug_haptics_force_waveforms"

    fun forceWaveforms(context: Context): Boolean =
        context.getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE).getBoolean(FORCE_WAVEFORMS, false)

    fun setForceWaveforms(context: Context, enabled: Boolean) {
        context.getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(FORCE_WAVEFORMS, enabled).apply()
    }

    fun feedbackLevel(context: Context): HapticFeedbackLevel = HapticEngine.feedbackLevel(context)

    fun setFeedbackLevel(context: Context, level: HapticFeedbackLevel) {
        HapticEngine.setFeedbackLevel(context, level)
    }

    fun previewIntensity(context: Context, level: HapticFeedbackLevel): () -> Unit =
        HapticEngine.previewIntensity(context, level, forceWaveforms(context))

    fun activeTierLabel(context: Context): String =
        HapticEngine.activeTierLabel(context, forceWaveforms(context))

    fun canPreviewPrimitive(view: View, primitive: Int): Boolean =
        primitive in 1..8 && HapticEngine.hasVibrator(view.context)

    fun supportsPrimitive(view: View, primitive: Int): Boolean =
        primitive in HapticEngine.supportedPrimitives(view.context)

    fun quickRise(view: View) {
        HapticEngine.play(
            context = view.context,
            interaction = HapticInteraction.QUICK_RISE,
            forceFallback = forceWaveforms(view.context),
            pauseDynamicFeedback = true,
            viewEnabled = view.isHapticFeedbackEnabled,
        )
    }

    /** Continuous, cancellable fade-in over the supplied animation feedback duration. */
    fun animationRise(view: View, durationMs: Long): () -> Unit {
        val context = view.context
        if (durationMs <= 0 || !HapticEngine.isTouchFeedbackPermitted(context, view.isHapticFeedbackEnabled)) return {}
        if (HapticEngine.feedbackLevel(context).value < HapticFeedbackLevel.SYSTEM.value) return {}
        if (!HapticEngine.hasVibrator(context)) return {}
        val ramp = AnimationHapticRamp.create(durationMs, HapticEngine.hasAmplitudeControl(context))
        HapticEngine.vibrateEffect(context, VibrationEffect.createWaveform(ramp.timings, ramp.amplitudes, -1))
        return { HapticEngine.cancel(context) }
    }

    /** Keep the complete accent inside the visible Brief title transition. */
    fun briefReveal(view: View, availableMs: Long): () -> Unit {
        val context = view.context
        if (availableMs < 64 || !HapticEngine.isTouchFeedbackPermitted(context, view.isHapticFeedbackEnabled)) return {}
        val level = HapticEngine.feedbackLevel(context)
        if (level.value < HapticFeedbackLevel.SYSTEM.value) return {}
        val expressive = level == HapticFeedbackLevel.EXPRESSIVE
        if (expressive && ExpressiveHaptics.reveal.waveformFits(availableMs)) {
            return HapticEngine.playPattern(
                context, ExpressiveHaptics.reveal, forceWaveforms(context), view.isHapticFeedbackEnabled,
                availableMs = availableMs.coerceAtMost(450),
            )
        }
        if (!forceWaveforms(context) && Build.VERSION.SDK_INT >= 31) {
            val supported = HapticEngine.supportedPrimitives(context)
            if (PRIMITIVE_QUICK_RISE in supported && PRIMITIVE_QUICK_FALL in supported) {
                val durations = runCatching {
                    HapticEngine.vibrator(context)?.getPrimitiveDurations(PRIMITIVE_QUICK_RISE, PRIMITIVE_QUICK_FALL)
                }.getOrNull()
                if (durations?.size == 2 && durations.all { it > 0 } && durations.sum() <= availableMs.coerceAtMost(280)) {
                    val effect = VibrationEffect.startComposition()
                        .addPrimitive(PRIMITIVE_QUICK_RISE, if (expressive) 0.32f else 0.23f)
                        .addPrimitive(PRIMITIVE_QUICK_FALL, if (expressive) 0.22f else 0.16f)
                        .compose()
                    return HapticEngine.vibrateCancellable(context, effect)
                }
            }
        }
        if (!HapticEngine.hasAmplitudeControl(context)) return {}
        val envelope = AnimationHapticRamp.reveal(availableMs, if (expressive) 63 else 46) ?: return {}
        return HapticEngine.vibrateCancellable(
            context, VibrationEffect.createWaveform(envelope.timings, envelope.amplitudes, -1),
        )
    }

    /** Plays any semantic MSDL [HapticInteraction] token (used by debug playground and actions). */
    fun playToken(view: View, interaction: HapticInteraction, ignoreFeedbackLevel: Boolean = false) {
        HapticEngine.play(
            context = view.context,
            interaction = interaction,
            forceFallback = forceWaveforms(view.context),
            pauseDynamicFeedback = true,
            viewEnabled = view.isHapticFeedbackEnabled,
            ignoreFeedbackLevel = ignoreFeedbackLevel,
        )
    }

    /** Debug previews use MSDL-calibrated per-primitive compositions and fallbacks. */
    fun previewPrimitive(view: View, primitive: Int, scale: Float? = null, preview: Boolean = false): () -> Unit {
        val context = view.context
        if (!canPreviewPrimitive(view, primitive)) return {}
        HapticEngine.playPrimitivePreview(
            context = context,
            primitiveId = primitive,
            scaleOverride = scale,
            forceFallback = forceWaveforms(context),
            viewEnabled = view.isHapticFeedbackEnabled,
            preview = preview,
        )
        return { HapticEngine.cancel(context) }
    }

    fun primitivePreviewSummary(context: Context, primitive: Int): String {
        val scale = HapticPatternRepository.primitiveDefaultScale(primitive)
        val scaleLabel = String.format(java.util.Locale.US, "MSDL %.2f", scale)
        val forced = forceWaveforms(context)
        val tier = when {
            forced -> "Waveform fallback (forced)"
            primitive in HapticEngine.supportedPrimitives(context) -> "Native primitive"
            else -> "MSDL fallback"
        }
        return "$scaleLabel · $tier"
    }

    /** Leave taps and scrolling time to cancel without changing the long-press deadline. */
    fun startHoldRamp(view: View, durationMs: Long, expressiveOnly: Boolean = false): () -> Unit {
        val delayMs = minOf(if (expressiveOnly) 150L else 90L, durationMs.coerceAtLeast(0))
        var cancelActiveRamp: (() -> Unit)? = null
        val start = Runnable {
            if (!view.isAttachedToWindow) return@Runnable
            if (expressiveOnly && feedbackLevel(view.context) != HapticFeedbackLevel.EXPRESSIVE) return@Runnable
            cancelActiveRamp = playHoldRamp(view, durationMs - delayMs)
        }
        view.postDelayed(start, delayMs)
        return {
            view.removeCallbacks(start)
            cancelActiveRamp?.invoke()
            cancelActiveRamp = null
        }
    }

    /** Cancellable perception-compensated pulses build in strength; edit-mode pop supplies the peak. */
    private fun playHoldRamp(view: View, durationMs: Long): () -> Unit {
        val context = view.context
        if (durationMs <= 0 || !HapticEngine.isTouchFeedbackPermitted(context, view.isHapticFeedbackEnabled)) return {}
        val level = HapticEngine.feedbackLevel(context)
        if (level.value < HapticFeedbackLevel.SYSTEM.value) return {}
        if (level == HapticFeedbackLevel.EXPRESSIVE && durationMs >= 100) {
            return HapticEngine.playPattern(
                context, ExpressiveHaptics.hold(durationMs), forceWaveforms(context), view.isHapticFeedbackEnabled,
                availableMs = durationMs,
            )
        }
        val vib = HapticEngine.vibrator(context)?.takeIf { it.hasVibrator() } ?: return {}
        if (!forceWaveforms(context) && Build.VERSION.SDK_INT >= 30) {
            val supported = HapticEngine.supportedPrimitives(context)
            val primitive = when {
                HapticPatternRepository.PRIMITIVE_LOW_TICK in supported -> HapticPatternRepository.PRIMITIVE_LOW_TICK
                HapticPatternRepository.PRIMITIVE_TICK in supported -> HapticPatternRepository.PRIMITIVE_TICK
                else -> 0
            }
            if (primitive != 0) {
                val primitiveDuration = if (Build.VERSION.SDK_INT >= 31) {
                    runCatching { vib.getPrimitiveDurations(primitive).firstOrNull() }.getOrNull()?.coerceAtLeast(1) ?: 12
                } else 12
                val steps = (durationMs / maxOf(primitiveDuration, 35)).toInt().coerceIn(2, 8)
                val interval = (durationMs / steps).toInt()
                val composition = VibrationEffect.startComposition()
                repeat(steps) { index ->
                    val linear = index.toFloat() / (steps - 1)
                    val perceived = HapticPatternRepository.perceiveScale(0.22f + 0.58f * linear)
                    composition.addPrimitive(
                        primitive,
                        perceived,
                        if (index == 0) 0 else (interval - primitiveDuration).coerceAtLeast(0),
                    )
                }
                return HapticEngine.vibrateCancellable(context, composition.compose())
            }
        }
        val steps = 12
        val timings = LongArray(steps + 2) { durationMs.coerceAtLeast(steps.toLong()) / steps }
        timings[0] = 1
        timings[steps] += durationMs % steps
        timings[steps + 1] = 6
        val amplitudes = IntArray(steps + 2) { index ->
            if (index == 0 || index == steps + 1) 0 else {
                val linear = (index - 1).toFloat() / (steps - 1)
                val perceived = HapticPatternRepository.perceiveScale(linear)
                (34 + 92 * perceived).toInt().coerceIn(1, 255)
            }
        }
        val spec = HapticWaveformSpec(timings, amplitudes)
        val effect = if (HapticEngine.hasAmplitudeControl(context)) {
            VibrationEffect.createWaveform(spec.timings, spec.amplitudes, -1)
        } else {
            VibrationEffect.createWaveform(spec.onOffTimings(), -1)
        }
        return HapticEngine.vibrateCancellable(context, effect)
    }

    private fun playExpressive(view: View, pattern: HapticPattern) {
        HapticEngine.playPattern(view.context, pattern, forceWaveforms(view.context), view.isHapticFeedbackEnabled)
    }

    fun editModePop(view: View, entering: Boolean) {
        if (feedbackLevel(view.context) == HapticFeedbackLevel.EXPRESSIVE) {
            playExpressive(view, if (entering) ExpressiveHaptics.lift else ExpressiveHaptics.settle)
        } else {
            playToken(view, if (entering) HapticInteraction.EDIT_ENTER else HapticInteraction.EDIT_EXIT)
        }
    }

    fun longPress(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.LONG_PRESS, HapticFeedbackLevel.MINIMAL)
    }

    fun dragPickup(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.DRAG_START, HapticFeedbackLevel.MINIMAL, ExpressiveHaptics.lift)
    }

    fun dynamicTexture(view: View, scale: Float, preview: Boolean = false, shortPulse: Boolean = false) {
        HapticEngine.playDynamicTexture(
            context = view.context,
            scale = scale,
            forceFallback = forceWaveforms(view.context),
            viewEnabled = view.isHapticFeedbackEnabled,
            preview = preview,
            shortPulse = shortPulse,
        )
    }

    fun selection(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.SEGMENT_FREQUENT_TICK)
    }

    fun segmentTick(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.SEGMENT_TICK)
    }

    fun confirm(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.CONFIRM, expressive = ExpressiveHaptics.confirm)
    }

    fun reject(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.REJECT, HapticFeedbackLevel.MINIMAL, ExpressiveHaptics.reject)
    }

    fun refresh(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.VIRTUAL_KEY, expressive = ExpressiveHaptics.refresh)
    }

    fun clockTick(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.CLOCK_TICK)
    }

    private fun platformCue(
        view: View,
        constant: Int,
        minimum: HapticFeedbackLevel = HapticFeedbackLevel.SYSTEM,
        expressive: HapticPattern? = null,
    ) {
        val level = feedbackLevel(view.context)
        if (level.value < minimum.value) return
        if (level == HapticFeedbackLevel.EXPRESSIVE && expressive != null) {
            return playExpressive(view, expressive)
        }
        // Leave repeated ticks and System feedback to the device.
        if (ViewCompat.performHapticFeedback(view, constant)) HapticEngine.pauseDynamicFeedback()
    }
}
