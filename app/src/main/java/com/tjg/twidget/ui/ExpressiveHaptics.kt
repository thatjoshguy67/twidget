package com.tjg.twidget.ui

import com.tjg.twidget.ui.HapticPatternRepository.PRIMITIVE_CLICK
import com.tjg.twidget.ui.HapticPatternRepository.PRIMITIVE_QUICK_FALL
import com.tjg.twidget.ui.HapticPatternRepository.PRIMITIVE_QUICK_RISE
import com.tjg.twidget.ui.HapticPatternRepository.PRIMITIVE_TICK

/** App gestures with their own rhythm. Keep the raw MSDL tokens available for comparison. */
internal object ExpressiveHaptics {
    // A little skip, a firm landing and a softer rebound. Also the Appearance sample.
    val confirm = HapticPattern(
        steps = listOf(
            HapticStep(PRIMITIVE_TICK, 0.62f),
            HapticStep(PRIMITIVE_CLICK, 0.95f, 36),
            HapticStep(PRIMITIVE_TICK, 0.54f, 72),
        ),
        waveformFallback = HapticWaveformSpec(
            longArrayOf(10, 36, 18, 72, 9),
            intArrayOf(132, 0, 218, 0, 116),
        ),
    )

    val reject = HapticPattern(
        steps = listOf(HapticStep(PRIMITIVE_CLICK, 0.92f), HapticStep(PRIMITIVE_CLICK, 0.68f, 92)),
        waveformFallback = HapticWaveformSpec(longArrayOf(24, 92, 18), intArrayOf(206, 0, 152)),
    )

    val refresh = HapticPattern(
        steps = listOf(HapticStep(PRIMITIVE_TICK, 0.5f), HapticStep(PRIMITIVE_QUICK_RISE, 0.62f, 28)),
        waveformFallback = HapticWaveformSpec(
            longArrayOf(10, 28, 14, 14, 14, 14),
            intArrayOf(108, 0, 36, 66, 104, 152),
        ),
    )

    /** Accelerate towards the edit transition, leaving room for the final lift. */
    fun hold(durationMs: Long): HapticPattern {
        val count = (durationMs / 55).toInt().coerceIn(2, 8)
        // Budget 20 ms per tick. Slower hardware uses the timed pulse train instead.
        val gapBudget = durationMs - 20 * count
        val weights = (count + 1 downTo 2).sum()
        val timings = LongArray(count * 2 - 1)
        val amplitudes = IntArray(timings.size)
        val steps = List(count) { index ->
            val progress = index.toFloat() / (count - 1)
            val gap = if (index == 0) 0 else (gapBudget * (count + 2 - index) / weights).toInt()
            if (index > 0) timings[2 * index - 1] = gap.toLong()
            timings[2 * index] = 8L + (8 * progress).toLong()
            amplitudes[2 * index] = 82 + (72 * progress).toInt()
            HapticStep(PRIMITIVE_TICK, 0.32f + 0.46f * progress, gap)
        }
        return HapticPattern(steps, waveformFallback = HapticWaveformSpec(timings, amplitudes))
    }

    val lift = HapticPattern(
        steps = listOf(HapticStep(PRIMITIVE_QUICK_RISE, 0.58f), HapticStep(PRIMITIVE_CLICK, 0.9f, 32)),
        waveformFallback = HapticWaveformSpec(
            longArrayOf(14, 14, 14, 14, 32, 18),
            intArrayOf(40, 72, 108, 148, 0, 204),
        ),
    )

    val settle = HapticPattern(
        steps = listOf(HapticStep(PRIMITIVE_CLICK, 0.74f), HapticStep(PRIMITIVE_QUICK_FALL, 0.48f, 40)),
        waveformFallback = HapticWaveformSpec(
            longArrayOf(16, 40, 14, 14, 14, 14),
            intArrayOf(168, 0, 124, 96, 64, 28),
        ),
    )

    // A wave followed by two faint echoes, only when there's room in the title animation.
    val reveal = HapticPattern(
        steps = listOf(
            HapticStep(PRIMITIVE_QUICK_RISE, 0.36f),
            HapticStep(PRIMITIVE_QUICK_FALL, 0.26f),
            HapticStep(PRIMITIVE_TICK, 0.36f, 58),
            HapticStep(PRIMITIVE_TICK, 0.24f, 86),
        ),
        waveformFallback = HapticWaveformSpec(
            longArrayOf(20, 20, 20, 20, 20, 20, 20, 20, 58, 13, 86, 9),
            intArrayOf(8, 26, 56, 80, 80, 56, 26, 8, 0, 62, 0, 44),
        ),
    )
}
