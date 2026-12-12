package com.tjg.twidget.ui

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.multisensory.MultisensoryManager
import android.provider.Settings
import androidx.annotation.RequiresApi
import com.tjg.twidget.data.TwidgetStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.pow
import kotlin.math.roundToInt

/** User-selectable haptic feedback intensity tier. Higher levels include lower ones. */
internal enum class HapticFeedbackLevel(val value: Int, val stored: String) {
    OFF(0, "off"),
    MINIMAL(1, "minimal"),
    SYSTEM(2, "system"),
    EXPRESSIVE(3, "expressive");

    companion object {
        fun fromStored(value: String?): HapticFeedbackLevel =
            entries.firstOrNull { it.stored == value } ?: SYSTEM
    }
}

/** Semantic interaction tokens modelled after AOSP MSDL. */
internal enum class HapticInteraction(val minimumLevel: HapticFeedbackLevel) {
    TAP_LOW(HapticFeedbackLevel.EXPRESSIVE),
    TAP(HapticFeedbackLevel.SYSTEM),
    TAP_HIGH(HapticFeedbackLevel.SYSTEM),
    LONG_PRESS(HapticFeedbackLevel.MINIMAL),
    DOUBLE_TAP(HapticFeedbackLevel.SYSTEM),
    TOGGLE_ON(HapticFeedbackLevel.SYSTEM),
    TOGGLE_OFF(HapticFeedbackLevel.SYSTEM),
    EDIT_ENTER(HapticFeedbackLevel.SYSTEM),
    EDIT_EXIT(HapticFeedbackLevel.SYSTEM),
    CONFIRM(HapticFeedbackLevel.SYSTEM),
    REJECT(HapticFeedbackLevel.MINIMAL),
    FAILURE_HIGH(HapticFeedbackLevel.MINIMAL),
    ALERT_LOW(HapticFeedbackLevel.EXPRESSIVE),
    ALERT(HapticFeedbackLevel.SYSTEM),
    ALERT_HIGH(HapticFeedbackLevel.MINIMAL),
    DRAG_THRESHOLD(HapticFeedbackLevel.SYSTEM),
    DRAG_DISCRETE(HapticFeedbackLevel.SYSTEM),
    DRAG_CONTINUOUS(HapticFeedbackLevel.SYSTEM),
    QUICK_RISE(HapticFeedbackLevel.EXPRESSIVE),
    NAVIGATION_TICK(HapticFeedbackLevel.EXPRESSIVE),
}

internal data class HapticStep(
    val primitiveId: Int,
    val scale: Float = 1.0f,
    val delayMs: Int = 0,
) {
    init {
        require(scale in 0.0f..1.0f) { "Scale must be between 0.0 and 1.0, was $scale" }
        require(delayMs >= 0) { "Delay must be non-negative, was $delayMs" }
    }
}

internal data class HapticWaveformSpec(
    val timings: LongArray,
    val amplitudes: IntArray,
) {
    fun scaled(factor: Float): HapticWaveformSpec = copy(
        amplitudes = IntArray(amplitudes.size) { index ->
            (amplitudes[index] * factor).roundToInt().coerceIn(0, 255)
        },
    )

    /**
     * Vibrators without amplitude control play every non-zero step at full strength.
     * Keep only steps above half the peak amplitude so ramps stay crisp instead of buzzing.
     */
    fun onOffTimings(): LongArray {
        val maxAmp = amplitudes.maxOrNull() ?: 0
        if (maxAmp <= 0) return longArrayOf(0L)
        val threshold = maxAmp / 2
        val result = mutableListOf(0L)
        timings.forEachIndexed { index, duration ->
            val on = amplitudes[index] > threshold
            if (on == (result.lastIndex % 2 == 1)) {
                result[result.lastIndex] += duration
            } else {
                result += duration
            }
        }
        return result.toLongArray()
    }
}

internal data class HapticPattern(
    val steps: List<HapticStep>,
    val predefinedFallbackEffect: Int? = null,
    val waveformFallback: HapticWaveformSpec? = null,
) {
    val primitiveIds: IntArray get() = steps.map { it.primitiveId }.distinct().toIntArray()

    fun compositionFits(durationsMs: IntArray, availableMs: Long): Boolean =
        durationsMs.size == steps.size && durationsMs.all { it > 0 } &&
            durationsMs.sum() + steps.sumOf { it.delayMs } <= availableMs

    fun waveformFits(availableMs: Long): Boolean =
        waveformFallback != null && waveformFallback.timings.sum() <= availableMs

    fun withScaleOverride(scale: Float): HapticPattern {
        val clamped = scale.coerceIn(0f, 1f)
        return copy(steps = steps.map { it.copy(scale = clamped) })
    }
}

/** Pure, testable MSDL token repository. */
internal object HapticPatternRepository {
    const val PRIMITIVE_CLICK = 1
    const val PRIMITIVE_THUD = 2
    const val PRIMITIVE_SPIN = 3
    const val PRIMITIVE_QUICK_RISE = 4
    const val PRIMITIVE_SLOW_RISE = 5
    const val PRIMITIVE_QUICK_FALL = 6
    const val PRIMITIVE_TICK = 7
    const val PRIMITIVE_LOW_TICK = 8

    // Mirrors VibrationEffect.EFFECT_CLICK / EFFECT_TICK / EFFECT_DOUBLE_CLICK constants
    // so unit tests run cleanly on the JVM without Android stubs.
    const val EFFECT_CLICK = 0
    const val EFFECT_DOUBLE_CLICK = 1
    const val EFFECT_TICK = 2

    private val confirmPattern = HapticPattern(
        steps = listOf(
            HapticStep(PRIMITIVE_CLICK, scale = 1.0f),
            HapticStep(PRIMITIVE_CLICK, scale = 1.0f, delayMs = 52),
        ),
        waveformFallback = HapticWaveformSpec(
            timings = longArrayOf(10, 10, 10, 52, 10, 10, 10),
            amplitudes = intArrayOf(10, 255, 20, 0, 10, 255, 20),
        ),
    )

    private val patterns: Map<HapticInteraction, HapticPattern> = mapOf(
        HapticInteraction.TAP_LOW to HapticPattern(
            steps = listOf(HapticStep(PRIMITIVE_CLICK, scale = 0.3f)),
            predefinedFallbackEffect = EFFECT_CLICK,
        ),
        HapticInteraction.TAP to HapticPattern(
            steps = listOf(HapticStep(PRIMITIVE_CLICK, scale = 0.7f)),
            predefinedFallbackEffect = EFFECT_CLICK,
        ),
        HapticInteraction.TAP_HIGH to HapticPattern(
            steps = listOf(HapticStep(PRIMITIVE_CLICK, scale = 0.8f)),
            predefinedFallbackEffect = EFFECT_CLICK,
        ),
        HapticInteraction.LONG_PRESS to HapticPattern(
            steps = listOf(HapticStep(PRIMITIVE_CLICK, scale = 1.0f)),
            predefinedFallbackEffect = EFFECT_CLICK,
        ),
        HapticInteraction.DOUBLE_TAP to HapticPattern(
            steps = listOf(
                HapticStep(PRIMITIVE_CLICK, scale = 0.7f),
                HapticStep(PRIMITIVE_CLICK, scale = 1.0f, delayMs = 100),
            ),
            predefinedFallbackEffect = EFFECT_DOUBLE_CLICK,
        ),
        HapticInteraction.TOGGLE_ON to confirmPattern,
        HapticInteraction.TOGGLE_OFF to confirmPattern,
        HapticInteraction.EDIT_ENTER to HapticPattern(
            steps = listOf(HapticStep(PRIMITIVE_CLICK, scale = 0.8f)),
            predefinedFallbackEffect = EFFECT_CLICK,
        ),
        HapticInteraction.EDIT_EXIT to HapticPattern(
            steps = listOf(HapticStep(PRIMITIVE_CLICK, scale = 0.5f)),
            predefinedFallbackEffect = EFFECT_TICK,
        ),
        HapticInteraction.CONFIRM to confirmPattern,
        HapticInteraction.REJECT to HapticPattern(
            steps = listOf(
                HapticStep(PRIMITIVE_CLICK, scale = 1.0f),
                HapticStep(PRIMITIVE_CLICK, scale = 1.0f, delayMs = 114),
                HapticStep(PRIMITIVE_CLICK, scale = 1.0f, delayMs = 114),
            ),
            waveformFallback = HapticWaveformSpec(
                timings = longArrayOf(10, 10, 10, 114, 10, 10, 10, 114, 10, 10, 10),
                amplitudes = intArrayOf(10, 255, 20, 0, 10, 255, 20, 0, 10, 255, 20),
            ),
        ),
        HapticInteraction.FAILURE_HIGH to HapticPattern(
            steps = listOf(
                HapticStep(PRIMITIVE_SPIN, scale = 1.0f),
                HapticStep(PRIMITIVE_SPIN, scale = 1.0f, delayMs = 56),
                HapticStep(PRIMITIVE_SPIN, scale = 1.0f, delayMs = 56),
            ),
            waveformFallback = HapticWaveformSpec(
                timings = longArrayOf(20, 20, 3, 43, 20, 20, 3, 56, 20, 20, 3, 43, 20, 20, 3),
                amplitudes = intArrayOf(40, 80, 40, 0, 40, 80, 40, 0, 40, 80, 40, 0, 40, 80, 40),
            ),
        ),
        HapticInteraction.ALERT_LOW to HapticPattern(
            steps = listOf(
                HapticStep(PRIMITIVE_TICK, scale = 1.0f),
                HapticStep(PRIMITIVE_TICK, scale = 1.0f, delayMs = 52),
                HapticStep(PRIMITIVE_THUD, scale = 0.8f, delayMs = 114),
            ),
            waveformFallback = HapticWaveformSpec(
                timings = longArrayOf(10, 52, 10, 114, 30),
                amplitudes = intArrayOf(100, 0, 100, 0, 180),
            ),
        ),
        HapticInteraction.ALERT to HapticPattern(
            steps = listOf(
                HapticStep(PRIMITIVE_CLICK, scale = 0.7f),
                HapticStep(PRIMITIVE_CLICK, scale = 0.7f, delayMs = 52),
                HapticStep(PRIMITIVE_THUD, scale = 1.0f, delayMs = 114),
            ),
            waveformFallback = HapticWaveformSpec(
                timings = longArrayOf(10, 52, 10, 114, 40),
                amplitudes = intArrayOf(180, 0, 180, 0, 255),
            ),
        ),
        HapticInteraction.ALERT_HIGH to HapticPattern(
            steps = listOf(
                HapticStep(PRIMITIVE_CLICK, scale = 1.0f),
                HapticStep(PRIMITIVE_CLICK, scale = 1.0f, delayMs = 52),
                HapticStep(PRIMITIVE_SPIN, scale = 1.0f, delayMs = 114),
            ),
            waveformFallback = HapticWaveformSpec(
                timings = longArrayOf(10, 52, 10, 114, 20, 10, 20, 10, 30),
                amplitudes = intArrayOf(255, 0, 255, 0, 255, 180, 255, 180, 255),
            ),
        ),
        HapticInteraction.DRAG_THRESHOLD to HapticPattern(
            steps = listOf(HapticStep(PRIMITIVE_CLICK, scale = 1.0f)),
            predefinedFallbackEffect = EFFECT_TICK,
        ),
        HapticInteraction.DRAG_DISCRETE to HapticPattern(
            steps = listOf(HapticStep(PRIMITIVE_TICK, scale = 0.5f)),
            predefinedFallbackEffect = EFFECT_TICK,
        ),
        HapticInteraction.DRAG_CONTINUOUS to HapticPattern(
            steps = List(5) { HapticStep(PRIMITIVE_LOW_TICK, scale = 0.3f) },
            waveformFallback = HapticWaveformSpec(
                timings = longArrayOf(10, 20, 20, 10),
                amplitudes = intArrayOf(10, 30, 50, 10),
            ),
        ),
        HapticInteraction.QUICK_RISE to HapticPattern(
            steps = listOf(HapticStep(PRIMITIVE_QUICK_RISE, scale = 0.7f)),
            waveformFallback = HapticWaveformSpec(
                timings = longArrayOf(10, 10, 10, 10, 10),
                amplitudes = intArrayOf(28, 56, 92, 132, 168),
            ),
        ),
        HapticInteraction.NAVIGATION_TICK to HapticPattern(
            steps = listOf(HapticStep(PRIMITIVE_TICK, scale = 0.6f)),
            predefinedFallbackEffect = EFFECT_TICK,
        ),
    )

    /** Representative samples. Minimal still needs a preview even though it filters ordinary taps. */
    fun intensityPreview(level: HapticFeedbackLevel): HapticPattern? = when (level) {
        HapticFeedbackLevel.OFF -> null
        HapticFeedbackLevel.MINIMAL -> primitivePattern(PRIMITIVE_TICK)
        HapticFeedbackLevel.SYSTEM -> primitivePattern(PRIMITIVE_CLICK)
        HapticFeedbackLevel.EXPRESSIVE -> ExpressiveHaptics.confirm
    }

    /** MSDL-calibrated standalone preview pattern for each Android VibrationEffect primitive ID (1..8). */
    fun primitivePattern(primitiveId: Int, scaleOverride: Float? = null): HapticPattern {
        val base = when (primitiveId) {
            PRIMITIVE_LOW_TICK -> HapticPattern(
                steps = List(5) { HapticStep(PRIMITIVE_LOW_TICK, scale = 0.3f) },
                waveformFallback = HapticWaveformSpec(
                    timings = longArrayOf(10, 20, 20, 10),
                    amplitudes = intArrayOf(10, 30, 50, 10),
                ),
            )
            PRIMITIVE_TICK -> HapticPattern(
                steps = listOf(HapticStep(PRIMITIVE_TICK, scale = 0.5f)),
                predefinedFallbackEffect = EFFECT_TICK,
                waveformFallback = HapticWaveformSpec(
                    timings = longArrayOf(8, 10, 8),
                    amplitudes = intArrayOf(20, 128, 20),
                ),
            )
            PRIMITIVE_CLICK -> HapticPattern(
                steps = listOf(HapticStep(PRIMITIVE_CLICK, scale = 0.7f)),
                predefinedFallbackEffect = EFFECT_CLICK,
                waveformFallback = HapticWaveformSpec(
                    timings = longArrayOf(8, 10, 8),
                    amplitudes = intArrayOf(20, 200, 25),
                ),
            )
            PRIMITIVE_THUD -> HapticPattern(
                steps = listOf(HapticStep(PRIMITIVE_THUD, scale = 0.8f)),
                waveformFallback = HapticWaveformSpec(
                    timings = longArrayOf(12, 24, 12),
                    amplitudes = intArrayOf(90, 180, 60),
                ),
            )
            PRIMITIVE_SPIN -> HapticPattern(
                steps = listOf(HapticStep(PRIMITIVE_SPIN, scale = 0.85f)),
                waveformFallback = HapticWaveformSpec(
                    timings = longArrayOf(20, 20, 3, 43, 20, 20, 3),
                    amplitudes = intArrayOf(40, 80, 40, 0, 40, 80, 40),
                ),
            )
            PRIMITIVE_SLOW_RISE -> HapticPattern(
                steps = listOf(HapticStep(PRIMITIVE_SLOW_RISE, scale = 0.65f)),
                waveformFallback = HapticWaveformSpec(
                    timings = longArrayOf(16, 16, 16, 16, 16, 16),
                    amplitudes = intArrayOf(22, 40, 64, 92, 124, 152),
                ),
            )
            PRIMITIVE_QUICK_RISE -> HapticPattern(
                steps = listOf(HapticStep(PRIMITIVE_QUICK_RISE, scale = 0.7f)),
                waveformFallback = HapticWaveformSpec(
                    timings = longArrayOf(10, 10, 10, 10, 10),
                    amplitudes = intArrayOf(28, 56, 92, 132, 168),
                ),
            )
            PRIMITIVE_QUICK_FALL -> HapticPattern(
                steps = listOf(HapticStep(PRIMITIVE_QUICK_FALL, scale = 0.65f)),
                waveformFallback = HapticWaveformSpec(
                    timings = longArrayOf(10, 10, 10, 10, 10),
                    amplitudes = intArrayOf(152, 116, 80, 46, 20),
                ),
            )
            else -> HapticPattern(
                steps = listOf(HapticStep(PRIMITIVE_CLICK, scale = 0.7f)),
                predefinedFallbackEffect = EFFECT_CLICK,
            )
        }
        return if (scaleOverride != null) base.withScaleOverride(scaleOverride) else base
    }

    fun primitiveDefaultScale(primitiveId: Int): Float =
        primitivePattern(primitiveId).steps.first().scale

    fun patternSummary(interaction: HapticInteraction): String =
        patternSummary(patterns.getValue(interaction), interaction.minimumLevel)

    fun patternSummary(pattern: HapticPattern, level: HapticFeedbackLevel): String {
        val stepsText = pattern.steps.joinToString(" → ") { step ->
            val name = primitiveName(step.primitiveId)
            val delay = if (step.delayMs > 0) "+${step.delayMs}ms " else ""
            "$delay$name ${String.format(java.util.Locale.US, "%.2f", step.scale)}"
        }
        return "$stepsText · ${level.stored.replaceFirstChar { it.uppercase() }}"
    }

    private fun primitiveName(id: Int): String = when (id) {
        PRIMITIVE_CLICK -> "CLICK"
        PRIMITIVE_THUD -> "THUD"
        PRIMITIVE_SPIN -> "SPIN"
        PRIMITIVE_SLOW_RISE -> "SLOW_RISE"
        PRIMITIVE_QUICK_RISE -> "QUICK_RISE"
        PRIMITIVE_QUICK_FALL -> "QUICK_FALL"
        PRIMITIVE_TICK -> "TICK"
        PRIMITIVE_LOW_TICK -> "LOW_TICK"
        else -> "#$id"
    }

    fun patternFor(interaction: HapticInteraction, level: HapticFeedbackLevel): HapticPattern? {
        if (level == HapticFeedbackLevel.OFF || level.value < interaction.minimumLevel.value) return null
        return patterns[interaction]
    }

    /** Logarithmic human vibration perception compensation (matches AOSP MSDL). */
    fun perceiveScale(linear: Float): Float =
        linear.coerceIn(0f, 1f).pow(PERCEPTION_EXPONENT).coerceIn(0f, 1f)

    private const val PERCEPTION_EXPONENT = 0.65f
}

/** Nanotime rate limiter for continuous frame-rate haptics. */
internal class HapticRateLimit(private val intervalNanos: Long) {
    @Volatile
    private var lastNanos: Long = 0L

    fun tryAcquire(nowNanos: Long = System.nanoTime()): Boolean {
        if (nowNanos - lastNanos >= intervalNanos) {
            lastNanos = nowNanos
            return true
        }
        return false
    }
}

/**
 * 4-tier MSDL haptic engine:
 * 1. Android 17 (API 37.2+) [MultisensoryManager] semantic tokens
 * 2. Cached rich primitive compositions (API 30+)
 * 3. Predefined platform effects (API 29+) & calibrated MSDL waveforms
 * 4. Peak-thresholded on/off fallback waveforms for non-amplitude motors
 *
 * All [Vibrator] IPC runs off the main thread behind a [Mutex], with dynamic-feedback
 * rate limiting and cue protection windows so continuous feedback never stomps discrete pops.
 */
internal object HapticEngine {
    private const val KEY_FEEDBACK_LEVEL = "haptics_feedback_level"
    private const val DYNAMIC_INTERVAL_NANOS = 60_000_000L
    private const val DYNAMIC_PAUSE_NANOS = 2 * DYNAMIC_INTERVAL_NANOS

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val dynamicRateLimit = HapticRateLimit(DYNAMIC_INTERVAL_NANOS)
    private var activeEffectOwner: Any? = null

    @Volatile
    private var dynamicResumeNanos = 0L

    private val dynamicGeneration = AtomicLong()

    @Volatile
    private var cachedVibrator: Vibrator? = null

    @Volatile
    private var cachedSupportedPrimitives: Set<Int>? = null

    @Volatile
    private var cachedSupportsRichHaptics: Boolean? = null

    @Volatile
    private var cachedHasAmplitudeControl: Boolean? = null

    fun feedbackLevel(context: Context): HapticFeedbackLevel =
        HapticFeedbackLevel.fromStored(
            context.applicationContext
                .getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE)
                .getString(KEY_FEEDBACK_LEVEL, null),
        )

    fun setFeedbackLevel(context: Context, level: HapticFeedbackLevel) {
        context.applicationContext
            .getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FEEDBACK_LEVEL, level.stored)
            .apply()
    }

    fun isTouchFeedbackPermitted(
        context: Context,
        viewEnabled: Boolean = true,
        ignoreFeedbackLevel: Boolean = false,
    ): Boolean {
        if (!viewEnabled) return false
        if (!ignoreFeedbackLevel && feedbackLevel(context) == HapticFeedbackLevel.OFF) return false
        // API 33+ passes VibrationAttributes.USAGE_TOUCH, which the platform natively gates
        // against the user's touch-haptics toggle and intensity slider.
        if (Build.VERSION.SDK_INT < 33) {
            @Suppress("DEPRECATION")
            if (Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) {
                return false
            }
        }
        return true
    }

    fun vibrator(context: Context): Vibrator? {
        cachedVibrator?.let { return it }
        return context.applicationContext.getSystemService(Vibrator::class.java)?.also { cachedVibrator = it }
    }

    fun hasVibrator(context: Context): Boolean = vibrator(context)?.hasVibrator() == true

    fun hasAmplitudeControl(context: Context): Boolean {
        cachedHasAmplitudeControl?.let { return it }
        return (vibrator(context)?.takeIf { it.hasVibrator() }?.hasAmplitudeControl() == true)
            .also { cachedHasAmplitudeControl = it }
    }

    @SuppressLint("WrongConstant")
    fun supportedPrimitives(context: Context): Set<Int> {
        cachedSupportedPrimitives?.let { return it }
        if (Build.VERSION.SDK_INT < 30) return emptySet<Int>().also { cachedSupportedPrimitives = it }
        val vib = vibrator(context)?.takeIf { it.hasVibrator() }
            ?: return emptySet<Int>().also { cachedSupportedPrimitives = it }
        val all = intArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val results = runCatching { vib.arePrimitivesSupported(*all) }.getOrNull() ?: BooleanArray(0)
        return all.filterIndexed { index, _ -> results.getOrNull(index) == true }.toSet()
            .also { cachedSupportedPrimitives = it }
    }

    fun supportsRichHaptics(context: Context): Boolean {
        cachedSupportsRichHaptics?.let { return it }
        val supported = supportedPrimitives(context)
        val core = setOf(
            HapticPatternRepository.PRIMITIVE_CLICK,
            HapticPatternRepository.PRIMITIVE_TICK,
            HapticPatternRepository.PRIMITIVE_LOW_TICK,
            HapticPatternRepository.PRIMITIVE_QUICK_RISE,
            HapticPatternRepository.PRIMITIVE_QUICK_FALL,
        )
        return supported.containsAll(core).also { cachedSupportsRichHaptics = it }
    }

    fun supportsMultisensory(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
            Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.CINNAMON_BUN_2

    fun activeTierLabel(context: Context, forceFallback: Boolean): String = when {
        !hasVibrator(context) -> "No vibrator"
        forceFallback -> "Fallback waveforms (forced)"
        supportsMultisensory() -> "MultisensoryManager (API 37.2+)"
        supportsRichHaptics(context) -> "Rich primitives (${supportedPrimitives(context).size}/8)"
        hasAmplitudeControl(context) -> "Predefined + amplitude waveforms"
        else -> "Predefined + on/off waveforms"
    }

    fun play(
        context: Context,
        interaction: HapticInteraction,
        forceFallback: Boolean = false,
        pauseDynamicFeedback: Boolean = false,
        viewEnabled: Boolean = true,
        ignoreFeedbackLevel: Boolean = false,
    ) {
        if (!isTouchFeedbackPermitted(context, viewEnabled, ignoreFeedbackLevel)) return
        val level = if (ignoreFeedbackLevel) HapticFeedbackLevel.EXPRESSIVE else feedbackLevel(context)
        val pattern = HapticPatternRepository.patternFor(interaction, level) ?: return
        val pauseNanos = if (pauseDynamicFeedback) DYNAMIC_PAUSE_NANOS else 0L

        if (!forceFallback && playMultisensory(context, interaction)) {
            pauseDynamic(pauseNanos)
            return
        }

        val vib = vibrator(context)?.takeIf { it.hasVibrator() } ?: return
        val effect = resolveEffect(context, pattern, forceFallback) ?: return
        vibrateAsync(vib, effect, pauseNanos)
    }

    fun previewIntensity(context: Context, level: HapticFeedbackLevel, forceFallback: Boolean): () -> Unit {
        val pattern = HapticPatternRepository.intensityPreview(level) ?: return {}
        return playPattern(context, pattern, forceFallback)
    }

    /** Custom rhythms must survive even when the platform provides a single semantic token. */
    fun playPattern(
        context: Context,
        pattern: HapticPattern,
        forceFallback: Boolean,
        viewEnabled: Boolean = true,
        availableMs: Long? = null,
    ): () -> Unit {
        if (!isTouchFeedbackPermitted(context, viewEnabled) || !hasVibrator(context)) return {}
        val effect = resolveEffect(context, pattern, forceFallback, availableMs) ?: return {}
        return vibrateCancellable(context, effect)
    }

    fun playPrimitivePreview(
        context: Context,
        primitiveId: Int,
        scaleOverride: Float? = null,
        forceFallback: Boolean = false,
        viewEnabled: Boolean = true,
        preview: Boolean = false,
    ) {
        if (!isTouchFeedbackPermitted(context, viewEnabled, preview)) return
        val vib = vibrator(context)?.takeIf { it.hasVibrator() } ?: return
        val basePattern = HapticPatternRepository.primitivePattern(primitiveId)
        val pattern = if (scaleOverride == null) basePattern else {
            val scale = scaleOverride.coerceIn(0f, 1f)
            if (scale == 0f) return
            basePattern.withScaleOverride(scale).copy(
                waveformFallback = basePattern.waveformFallback?.scaled(scale / basePattern.steps.first().scale),
            )
        }
        val effect = if (!forceFallback && Build.VERSION.SDK_INT >= 30 && primitiveId in supportedPrimitives(context)) {
            buildComposition(pattern)
        } else {
            if (scaleOverride != null && !hasAmplitudeControl(context)) return
            buildFallback(context, pattern, preferWaveform = true)
        } ?: return
        vibrateAsync(vib, effect, DYNAMIC_PAUSE_NANOS)
    }

    fun playDynamicTexture(
        context: Context,
        scale: Float,
        forceFallback: Boolean = false,
        viewEnabled: Boolean = true,
        preview: Boolean = false,
        shortPulse: Boolean = false,
    ) {
        if (scale <= 0f || !isTouchFeedbackPermitted(context, viewEnabled, preview)) return
        if (!preview && feedbackLevel(context) != HapticFeedbackLevel.EXPRESSIVE) return
        if (System.nanoTime() < dynamicResumeNanos) return
        if (!dynamicRateLimit.tryAcquire()) return
        val pattern = HapticPatternRepository.patternFor(
            HapticInteraction.DRAG_CONTINUOUS, HapticFeedbackLevel.EXPRESSIVE,
        ) ?: return
        val vib = vibrator(context)?.takeIf { it.hasVibrator() } ?: return
        val clamped = scale.coerceIn(0f, 1f)
        val effect = if (!forceFallback && Build.VERSION.SDK_INT >= 30 &&
            HapticPatternRepository.PRIMITIVE_LOW_TICK in supportedPrimitives(context)
        ) {
            val scaled = pattern.withScaleOverride(clamped)
            buildComposition(if (shortPulse) scaled.copy(steps = scaled.steps.take(1)) else scaled)
        } else {
            // A motor that only supports on/off cannot reproduce a changing texture.
            if (!hasAmplitudeControl(context)) return
            val fallbackPattern = if (shortPulse) {
                HapticPatternRepository.primitivePattern(HapticPatternRepository.PRIMITIVE_TICK)
            } else {
                pattern
            }
            val waveform = fallbackPattern.waveformFallback
                ?.scaled(clamped / fallbackPattern.steps.first().scale) ?: return
            VibrationEffect.createWaveform(waveform.timings, waveform.amplitudes, -1)
        }
        vibrateDynamicAsync(vib, effect)
    }

    fun pauseDynamicFeedback() = pauseDynamic(DYNAMIC_PAUSE_NANOS)

    fun discardPendingDynamicFeedback() {
        dynamicGeneration.incrementAndGet()
    }

    fun vibrateEffect(context: Context, effect: VibrationEffect, pauseDynamicFeedback: Boolean = false) {
        val vib = vibrator(context)?.takeIf { it.hasVibrator() } ?: return
        vibrateAsync(vib, effect, if (pauseDynamicFeedback) DYNAMIC_PAUSE_NANOS else 0L)
    }

    fun vibrateCancellable(context: Context, effect: VibrationEffect): () -> Unit {
        val vib = vibrator(context)?.takeIf { it.hasVibrator() } ?: return {}
        val owner = Any()
        val cancelled = AtomicBoolean()
        scope.launch {
            mutex.withLock {
                if (!cancelled.get()) {
                    vibrateNow(vib, effect, owner)
                    pauseDynamicFeedback()
                }
            }
        }
        return {
            if (cancelled.compareAndSet(false, true)) {
                scope.launch {
                    mutex.withLock {
                        if (activeEffectOwner === owner) {
                            activeEffectOwner = null
                            runCatching { vib.cancel() }
                        }
                    }
                }
            }
        }
    }

    fun cancel(context: Context) {
        val vib = vibrator(context)?.takeIf { it.hasVibrator() } ?: return
        scope.launch {
            mutex.withLock {
                activeEffectOwner = null
                runCatching { vib.cancel() }
            }
        }
    }

    private fun resolveEffect(
        context: Context,
        pattern: HapticPattern,
        forceFallback: Boolean,
        availableMs: Long? = null,
    ): VibrationEffect? {
        if (!forceFallback && Build.VERSION.SDK_INT >= 30 && supportsRichHaptics(context)) {
            val supported = supportedPrimitives(context)
            if (pattern.primitiveIds.all { it in supported }) {
                if (availableMs == null) return buildComposition(pattern)
                if (Build.VERSION.SDK_INT >= 31) {
                    val durations = getSupportedPrimitiveDurations(context, pattern.steps.map { it.primitiveId }.toIntArray())
                    if (durations != null && pattern.compositionFits(durations, availableMs)) return buildComposition(pattern)
                }
            }
        }
        if (availableMs != null && !pattern.waveformFits(availableMs)) return null
        return buildFallback(context, pattern, preferWaveform = forceFallback)
    }

    // The caller checks every ID against supportedPrimitives' platform whitelist.
    // Lint cannot infer those allowed constants through a spread IntArray.
    @RequiresApi(31)
    @SuppressLint("WrongConstant")
    private fun getSupportedPrimitiveDurations(context: Context, ids: IntArray): IntArray? =
        runCatching { vibrator(context)?.getPrimitiveDurations(*ids) }.getOrNull()

    @RequiresApi(30)
    private fun buildComposition(pattern: HapticPattern): VibrationEffect {
        val composition = VibrationEffect.startComposition()
        pattern.steps.forEach { step ->
            composition.addPrimitive(step.primitiveId, step.scale, step.delayMs)
        }
        return composition.compose()
    }

    private fun buildFallback(
        context: Context,
        pattern: HapticPattern,
        preferWaveform: Boolean,
    ): VibrationEffect? {
        val predefined = pattern.predefinedFallbackEffect
        if (predefined != null && Build.VERSION.SDK_INT >= 29 &&
            (!preferWaveform || pattern.waveformFallback == null)
        ) {
            val effectId = when (predefined) {
                HapticPatternRepository.EFFECT_DOUBLE_CLICK -> VibrationEffect.EFFECT_DOUBLE_CLICK
                HapticPatternRepository.EFFECT_TICK -> VibrationEffect.EFFECT_TICK
                else -> VibrationEffect.EFFECT_CLICK
            }
            return VibrationEffect.createPredefined(effectId)
        }
        val waveform = pattern.waveformFallback
        if (waveform != null) {
            return if (hasAmplitudeControl(context)) {
                VibrationEffect.createWaveform(waveform.timings, waveform.amplitudes, -1)
            } else {
                VibrationEffect.createWaveform(waveform.onOffTimings(), -1)
            }
        }
        // API 26-28 fallback for predefined-only tokens
        val ms = if (predefined == HapticPatternRepository.EFFECT_TICK) 8L else 12L
        return VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)
    }

    private fun playMultisensory(context: Context, interaction: HapticInteraction): Boolean {
        if (!supportsMultisensory()) return false
        return playMultisensoryApi37(context, interaction)
    }

    @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
    private fun playMultisensoryApi37(context: Context, interaction: HapticInteraction): Boolean {
        if (Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.CINNAMON_BUN_2) return false
        val manager = context.applicationContext.getSystemService(MultisensoryManager::class.java) ?: return false
        val token = when (interaction) {
            HapticInteraction.TAP_LOW -> MultisensoryManager.TOKEN_TAP_LOW_EMPHASIS
            HapticInteraction.TAP -> MultisensoryManager.TOKEN_TAP_MEDIUM_EMPHASIS
            HapticInteraction.TAP_HIGH, HapticInteraction.EDIT_ENTER -> MultisensoryManager.TOKEN_TAP_HIGH_EMPHASIS
            HapticInteraction.EDIT_EXIT -> MultisensoryManager.TOKEN_TAP_LOW_EMPHASIS
            HapticInteraction.LONG_PRESS -> MultisensoryManager.TOKEN_LONG_PRESS
            HapticInteraction.TOGGLE_ON -> MultisensoryManager.TOKEN_SWITCH_ON
            HapticInteraction.TOGGLE_OFF -> MultisensoryManager.TOKEN_SWITCH_OFF
            HapticInteraction.CONFIRM -> MultisensoryManager.TOKEN_SUCCESS
            HapticInteraction.REJECT -> MultisensoryManager.TOKEN_FAILURE
            HapticInteraction.FAILURE_HIGH -> MultisensoryManager.TOKEN_FAILURE_HIGH_EMPHASIS
            HapticInteraction.DRAG_THRESHOLD -> MultisensoryManager.TOKEN_DRAG_INDICATOR_THRESHOLD_LIMIT
            HapticInteraction.DRAG_DISCRETE -> MultisensoryManager.TOKEN_DRAG_INDICATOR_DISCRETE
            HapticInteraction.DRAG_CONTINUOUS -> MultisensoryManager.TOKEN_DRAG_INDICATOR_CONTINUOUS
            else -> return false
        }
        return runCatching {
            manager.playToken(token)
            true
        }.getOrDefault(false)
    }

    private fun pauseDynamic(pauseNanos: Long) {
        if (pauseNanos <= 0L) return
        dynamicResumeNanos = System.nanoTime() + pauseNanos
        discardPendingDynamicFeedback()
    }

    private fun vibrateAsync(vibrator: Vibrator, effect: VibrationEffect, pauseNanos: Long) {
        scope.launch {
            mutex.withLock {
                vibrateNow(vibrator, effect)
                pauseDynamic(pauseNanos)
            }
        }
    }

    private fun vibrateDynamicAsync(vibrator: Vibrator, effect: VibrationEffect) {
        val generationAtRequest = dynamicGeneration.get()
        if (System.nanoTime() < dynamicResumeNanos) return
        scope.launch {
            if (!mutex.tryLock()) return@launch
            try {
                if (generationAtRequest != dynamicGeneration.get() || System.nanoTime() < dynamicResumeNanos) return@launch
                vibrateNow(vibrator, effect)
            } finally {
                mutex.unlock()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrateNow(vibrator: Vibrator, effect: VibrationEffect, owner: Any? = null) {
        activeEffectOwner = owner
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                vibrator.vibrate(
                    effect,
                    VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build(),
                )
            } else {
                vibrator.vibrate(
                    effect,
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build(),
                )
            }
        }
    }
}
