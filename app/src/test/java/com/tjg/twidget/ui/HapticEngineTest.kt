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

    @Test fun feedbackLevelGatesSemanticTokens() {
        for (interaction in HapticInteraction.entries) {
            assertNull(HapticPatternRepository.patternFor(interaction, HapticFeedbackLevel.OFF))
            assertNotNull(HapticPatternRepository.patternFor(interaction, HapticFeedbackLevel.EXPRESSIVE))
        }
        assertNotNull(HapticPatternRepository.patternFor(HapticInteraction.LONG_PRESS, HapticFeedbackLevel.MINIMAL))
        assertNotNull(HapticPatternRepository.patternFor(HapticInteraction.REJECT, HapticFeedbackLevel.MINIMAL))
        assertNull(HapticPatternRepository.patternFor(HapticInteraction.CONFIRM, HapticFeedbackLevel.MINIMAL))
        assertNull(HapticPatternRepository.patternFor(HapticInteraction.QUICK_RISE, HapticFeedbackLevel.DEFAULT))
        assertNotNull(HapticPatternRepository.patternFor(HapticInteraction.CONFIRM, HapticFeedbackLevel.DEFAULT))
        assertNotNull(HapticPatternRepository.patternFor(HapticInteraction.DRAG_CONTINUOUS, HapticFeedbackLevel.DEFAULT))
    }

    @Test fun onOffFallbackKeepsOnlyPeakHalfSteps() {
        // CONFIRM waveform: timings [10, 10, 10, 52, 10, 10, 10], amps [10, 255, 20, 0, 10, 255, 20]
        // Threshold = 255 / 2 = 127 -> only the two 10ms 255-amp peaks stay ON.
        val spec = HapticPatternRepository.patternFor(
            HapticInteraction.CONFIRM,
            HapticFeedbackLevel.DEFAULT,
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
            HapticFeedbackLevel.DEFAULT,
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
