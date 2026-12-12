package com.tjg.twidget.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationHapticRampTest {
    @Test fun briefAccentFitsTheVisualTransitionAndSkipsLateFrames() {
        assertNull(AnimationHapticRamp.reveal(63, 46))
        for (available in listOf(64L, 119L, 4377L, 8754L)) {
            val envelope = checkNotNull(AnimationHapticRamp.reveal(available, 46))
            assertEquals(available.coerceAtMost(220), envelope.timings.sum())
            assertEquals(envelope.timings.size, envelope.amplitudes.size)
            assertTrue(envelope.timings.all { it > 0 })
            assertEquals(0, envelope.amplitudes.first())
            assertEquals(0, envelope.amplitudes.last())
        }
    }

    @Test fun briefAccentHasAQuietAttackAndRelease() {
        val amplitudes = checkNotNull(AnimationHapticRamp.reveal(4500, 46)).amplitudes.toList()
        val peak = amplitudes.indexOf(amplitudes.max())
        assertTrue(amplitudes[peak] in 44..46)
        assertTrue(amplitudes[1] <= 2)
        assertTrue(amplitudes.take(peak + 1).zipWithNext().all { (a, b) -> a <= b })
        assertTrue(amplitudes.drop(peak).zipWithNext().all { (a, b) -> a >= b })
    }

    @Test fun envelopeMatchesAnimationDurationIncludingRemaindersAndSpeedScaling() {
        for (duration in listOf(1L, 19L, 20L, 117L, 2633L, 5266L, 15001L)) {
            for (amplitudeControl in listOf(true, false)) {
                val ramp = AnimationHapticRamp.create(duration, amplitudeControl)
                assertEquals(duration, ramp.timings.sum())
                assertEquals(ramp.timings.size, ramp.amplitudes.size)
                assertTrue(ramp.timings.all { it > 0 })
            }
        }
    }

    @Test fun controlledAmplitudeStartsAtTheNewFloorAndRisesWithoutDropping() {
        val ramp = AnimationHapticRamp.create(2633L, true)
        assertEquals(28, ramp.amplitudes.first())
        assertEquals(108, ramp.amplitudes.last())
        assertTrue(ramp.amplitudes.toList().zipWithNext().all { (a, b) -> a <= b })
    }

    @Test fun fixedStrengthMotorIncreasesPulseDutyCycle() {
        val ramp = AnimationHapticRamp.create(2600L, false)
        val pulses = ramp.timings.indices.filter { ramp.amplitudes[it] == -1 }.map { ramp.timings[it] }
        assertTrue(pulses.first() < pulses.last())
        assertTrue(pulses.last() <= 9L)
        assertTrue(pulses.zipWithNext().all { (a, b) -> a <= b })
    }
}
