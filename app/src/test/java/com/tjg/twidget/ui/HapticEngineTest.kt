package com.tjg.twidget.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticEngineTest {
    @Test fun waveformScalingPreservesSilenceAndClampsPeaks() {
        val original = HapticWaveformSpec(longArrayOf(5, 10, 15), intArrayOf(0, 50, 150))
        val scaled = original.scaled(2f)
        assertArrayEquals(original.timings, scaled.timings)
        assertArrayEquals(intArrayOf(0, 100, 255), scaled.amplitudes)
        assertArrayEquals(intArrayOf(0, 50, 150), original.amplitudes)
    }

    @Test fun systemIsTheDefaultAndKeepsPreviousChoices() {
        assertEquals(HapticFeedbackLevel.SYSTEM, HapticFeedbackLevel.fromStored(null))
        assertEquals(HapticFeedbackLevel.SYSTEM, HapticFeedbackLevel.fromStored("default"))
        assertEquals(HapticFeedbackLevel.SYSTEM, HapticFeedbackLevel.fromStored("unknown"))
        HapticFeedbackLevel.entries.forEach { assertEquals(it, HapticFeedbackLevel.fromStored(it.stored)) }
    }

    @Test fun sliderSamplesAreDistinctEvenOnBasicVibrators() {
        assertNull(HapticPatternRepository.intensityPreview(HapticFeedbackLevel.OFF))
        val minimal = requireNotNull(HapticPatternRepository.intensityPreview(HapticFeedbackLevel.MINIMAL))
        val system = requireNotNull(HapticPatternRepository.intensityPreview(HapticFeedbackLevel.SYSTEM))
        val expressive = requireNotNull(HapticPatternRepository.intensityPreview(HapticFeedbackLevel.EXPRESSIVE))
        assertEquals(HapticPatternRepository.PRIMITIVE_TICK, minimal.steps.single().primitiveId)
        assertEquals(HapticPatternRepository.PRIMITIVE_CLICK, system.steps.single().primitiveId)
        assertEquals(ExpressiveHaptics.confirm, expressive)
        assertEquals(3, expressive.steps.size)
        assertTrue(expressive.steps[2].delayMs > expressive.steps[1].delayMs)
        assertTrue(expressive.steps[2].scale < expressive.steps[1].scale)
        assertTrue(minimal.steps.single().scale < system.steps.single().scale)
        assertTrue(system.steps.single().scale < expressive.steps[1].scale)
        assertEquals(HapticPatternRepository.EFFECT_TICK, minimal.predefinedFallbackEffect)
        assertEquals(HapticPatternRepository.EFFECT_CLICK, system.predefinedFallbackEffect)
        assertEquals(3, requireNotNull(expressive.waveformFallback).onOffTimings().size / 2)
    }

    @Test fun expressiveRevealIncludesPausesAndEchoesInItsTimeBudget() {
        val reveal = ExpressiveHaptics.reveal
        val durations = intArrayOf(150, 100, 20, 20)
        assertTrue(reveal.compositionFits(durations, 434))
        assertFalse(reveal.compositionFits(durations, 433))
        assertFalse(reveal.compositionFits(intArrayOf(150, 100, 20), 450))
        assertFalse(reveal.compositionFits(intArrayOf(150, 0, 20, 20), 450))
        assertTrue(reveal.waveformFits(326))
        assertFalse(reveal.waveformFits(325))
    }

    @Test fun riseEffectsUseAndroidPrimitiveIds() {
        assertEquals(android.os.VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
            ExpressiveHaptics.lift.steps.first().primitiveId)
        assertEquals(android.os.VibrationEffect.Composition.PRIMITIVE_SLOW_RISE,
            HapticPatternRepository.PRIMITIVE_SLOW_RISE)
    }

    @Test fun expressiveRhythmsSurviveOnOffMotors() {
        val patterns = listOf(
            ExpressiveHaptics.confirm, ExpressiveHaptics.reject, ExpressiveHaptics.refresh,
            ExpressiveHaptics.lift, ExpressiveHaptics.settle, ExpressiveHaptics.reveal,
        )
        val rhythms = patterns.map { pattern ->
            val waveform = requireNotNull(pattern.waveformFallback)
            assertEquals(waveform.timings.size, waveform.amplitudes.size)
            assertTrue(waveform.timings.all { it > 0 })
            assertTrue(waveform.timings.sum() <= if (pattern == ExpressiveHaptics.reveal) 420L else 180L)
            val rhythm = waveform.onOffTimings()
            assertEquals(1 + pattern.steps.count { it.delayMs > 0 }, rhythm.size / 2)
            rhythm.toList()
        }
        assertEquals(patterns.size, rhythms.distinct().size)
    }

    @Test fun expressiveHoldAcceleratesAndLeavesTimeForEditMode() {
        for (duration in listOf(100L, 160L, 260L, 310L, 410L, 910L, 1410L)) {
            val hold = ExpressiveHaptics.hold(duration)
            val steps = hold.steps
            assertTrue(steps.zipWithNext().all { (a, b) -> a.scale < b.scale })
            assertTrue(steps.drop(1).zipWithNext().all { (a, b) -> a.delayMs > b.delayMs })
            val waveform = requireNotNull(hold.waveformFallback)
            assertEquals(steps.size, waveform.onOffTimings().size / 2)
            assertTrue(waveform.timings.sum() < duration)
            assertTrue(steps.sumOf { it.delayMs + 20 } < duration)
        }
    }

    @Test fun feedbackLevelGatesSemanticTokens() {
        for (interaction in HapticInteraction.entries) {
            assertNull(HapticPatternRepository.patternFor(interaction, HapticFeedbackLevel.OFF))
            assertNotNull(HapticPatternRepository.patternFor(interaction, HapticFeedbackLevel.EXPRESSIVE))
        }
        assertNotNull(HapticPatternRepository.patternFor(HapticInteraction.LONG_PRESS, HapticFeedbackLevel.MINIMAL))
        assertNotNull(HapticPatternRepository.patternFor(HapticInteraction.REJECT, HapticFeedbackLevel.MINIMAL))
        assertNull(HapticPatternRepository.patternFor(HapticInteraction.CONFIRM, HapticFeedbackLevel.MINIMAL))
        assertNull(HapticPatternRepository.patternFor(HapticInteraction.QUICK_RISE, HapticFeedbackLevel.SYSTEM))
        assertNotNull(HapticPatternRepository.patternFor(HapticInteraction.CONFIRM, HapticFeedbackLevel.SYSTEM))
        assertNotNull(HapticPatternRepository.patternFor(HapticInteraction.DRAG_CONTINUOUS, HapticFeedbackLevel.SYSTEM))
    }

    @Test fun onOffFallbackKeepsOnlyPeakHalfSteps() {
        // CONFIRM waveform: timings [10, 10, 10, 52, 10, 10, 10], amps [10, 255, 20, 0, 10, 255, 20]
        // Threshold = 255 / 2 = 127 -> only the two 10ms 255-amp peaks stay ON.
        val spec = HapticPatternRepository.patternFor(
            HapticInteraction.CONFIRM,
            HapticFeedbackLevel.SYSTEM,
        )!!.waveformFallback!!
        assertArrayEquals(longArrayOf(10, 10, 72, 10, 10), spec.onOffTimings())
    }

    @Test fun perceptionScaleCompensatesLowValuesAndClamps() {
        assertEquals(0f, HapticPatternRepository.perceiveScale(-0.5f), 0.0001f)
        assertEquals(1f, HapticPatternRepository.perceiveScale(1.5f), 0.0001f)
        // Concave exponent boosts subtle linear values so the motor stays perceptible.
        assertTrue(HapticPatternRepository.perceiveScale(0.25f) > 0.25f)
        assertTrue(HapticPatternRepository.perceiveScale(0.25f) < HapticPatternRepository.perceiveScale(0.5f))
        assertTrue(HapticPatternRepository.perceiveScale(0.5f) < HapticPatternRepository.perceiveScale(0.75f))
    }

    @Test fun rateLimitSuppressesBurstWithinInterval() {
        val limiter = HapticRateLimit(50_000_000L)
        assertTrue(limiter.tryAcquire(100_000_000L))
        assertFalse(limiter.tryAcquire(120_000_000L))
        assertFalse(limiter.tryAcquire(149_999_999L))
        assertTrue(limiter.tryAcquire(150_000_000L))
    }

    @Test fun withScaleOverrideReplacesAllStepScalesAndPreservesPrimitives() {
        val continuous = HapticPatternRepository.patternFor(
            HapticInteraction.DRAG_CONTINUOUS,
            HapticFeedbackLevel.SYSTEM,
        )!!
        val overridden = continuous.withScaleOverride(0.8f)
        assertEquals(continuous.steps.size, overridden.steps.size)
        assertTrue(overridden.steps.all { it.scale == 0.8f })
        assertArrayEquals(continuous.primitiveIds, overridden.primitiveIds)
    }

    @Test fun calibratedPrimitivesUseMsdlScalesAndCompleteFallbacks() {
        assertEquals(0.3f, HapticPatternRepository.primitiveDefaultScale(HapticPatternRepository.PRIMITIVE_LOW_TICK), 0.001f)
        assertEquals(0.5f, HapticPatternRepository.primitiveDefaultScale(HapticPatternRepository.PRIMITIVE_TICK), 0.001f)
        assertEquals(0.7f, HapticPatternRepository.primitiveDefaultScale(HapticPatternRepository.PRIMITIVE_CLICK), 0.001f)
        assertEquals(0.8f, HapticPatternRepository.primitiveDefaultScale(HapticPatternRepository.PRIMITIVE_THUD), 0.001f)
        for (id in 1..8) {
            val pattern = HapticPatternRepository.primitivePattern(id)
            assertTrue(pattern.steps.isNotEmpty())
            assertTrue(pattern.predefinedFallbackEffect != null || pattern.waveformFallback != null)
        }
    }
}
