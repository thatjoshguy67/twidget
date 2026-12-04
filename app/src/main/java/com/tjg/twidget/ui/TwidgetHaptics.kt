package com.tjg.twidget.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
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
        if (HapticEngine.feedbackLevel(context).value < HapticFeedbackLevel.DEFAULT.value) return {}
        if (!HapticEngine.hasVibrator(context)) return {}
        val ramp = AnimationHapticRamp.create(durationMs, HapticEngine.hasAmplitudeControl(context))
        HapticEngine.vibrateEffect(context, VibrationEffect.createWaveform(ramp.timings, ramp.amplitudes, -1))
        return { HapticEngine.cancel(context) }
    }

    /** The caller supplies the visible animation's remaining, speed-scaled duration. */
    fun animationReveal(view: View, durationMs: Long, startProgress: Float): () -> Unit {
        val context = view.context
        if (durationMs <= 0 || !HapticEngine.isTouchFeedbackPermitted(context, view.isHapticFeedbackEnabled)) return {}
        if (HapticEngine.feedbackLevel(context).value < HapticFeedbackLevel.DEFAULT.value) return {}
        if (!HapticEngine.hasVibrator(context)) return {}
        val envelope = AnimationHapticRamp.reveal(durationMs, startProgress, HapticEngine.hasAmplitudeControl(context))
        HapticEngine.vibrateEffect(context, VibrationEffect.createWaveform(envelope.timings, envelope.amplitudes, -1))
        return { HapticEngine.cancel(context) }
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

    /** Give scrolling 90 ms to cancel before feedback begins; keep the original hold deadline. */
    fun startHoldRamp(view: View, durationMs: Long): () -> Unit {
        val delayMs = minOf(90L, durationMs.coerceAtLeast(0))
        var cancelActiveRamp: (() -> Unit)? = null
        val start = Runnable {
            if (view.isAttachedToWindow) cancelActiveRamp = playHoldRamp(view, durationMs - delayMs)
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
        if (HapticEngine.feedbackLevel(context).value < HapticFeedbackLevel.DEFAULT.value) return {}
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
                HapticEngine.vibrateEffect(context, composition.compose())
                return { HapticEngine.cancel(context) }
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
        HapticEngine.vibrateEffect(context, effect)
        return { HapticEngine.cancel(context) }
    }

    fun editModePop(view: View, entering: Boolean) {
        HapticEngine.play(
            context = view.context,
            interaction = if (entering) HapticInteraction.EDIT_ENTER else HapticInteraction.EDIT_EXIT,
            forceFallback = forceWaveforms(view.context),
            pauseDynamicFeedback = true,
            viewEnabled = view.isHapticFeedbackEnabled,
        )
    }

    fun longPress(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.LONG_PRESS)
    }

    fun dragPickup(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.DRAG_START)
    }

    fun dynamicTexture(view: View, scale: Float, preview: Boolean = false) {
        HapticEngine.playDynamicTexture(
            context = view.context,
            scale = scale,
            forceFallback = forceWaveforms(view.context),
            viewEnabled = view.isHapticFeedbackEnabled,
            preview = preview,
        )
    }

    fun selection(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.SEGMENT_FREQUENT_TICK)
    }

    fun confirm(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.CONFIRM)
    }

    fun reject(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.REJECT)
    }

    fun refresh(view: View) {
        platformCue(view, HapticFeedbackConstantsCompat.VIRTUAL_KEY)
    }

    private fun platformCue(view: View, constant: Int) {
        if (ViewCompat.performHapticFeedback(view, constant)) HapticEngine.pauseDynamicFeedback()
    }
}
