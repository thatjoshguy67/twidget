package com.tjg.twidget.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicHapticsTest {
    @Test fun dashboardDragOnlyPulsesForMeaningfulPrimaryPointerTravel() {
        val motion = DragHapticMotion(minimumTravel = 2f)
        assertFalse(motion.moved(20f, 30f))
        assertFalse(motion.moved(20f, 30f))
        assertFalse(motion.moved(20.6f, 30.8f))
        assertTrue(motion.moved(21.5f, 31.5f))
        assertFalse(motion.moved(21.5f, 31.5f))
        motion.reset()
        assertFalse(motion.moved(100f, 200f))
    }

    @Test fun continuousSliderTicksOnceOnEntryAndAgainAfterLeavingTheBookend() {
        var ticks = 0
        val pulses = mutableListOf<Float>()
        val slider = SliderHapticState(continuous = true, tick = { ticks++ }, texture = { pulses += it })

        slider.reset(0.5f)
        slider.update(0.96f)
        slider.update(0.97f)
        slider.update(0.96f)
        assertEquals(1, ticks)
        assertTrue(pulses.isEmpty())

        slider.update(0.94f)
        slider.update(0.97f)
        slider.update(0.04f)
        assertEquals(3, ticks)
    }

    @Test fun continuousSliderAccumulatesSmallMovesAndScalesWithPositionAndTravel() {
        val pulses = mutableListOf<Float>()
        val slider = SliderHapticState(continuous = true, tick = {}, texture = { pulses += it })
        slider.reset(0.20f)
        slider.update(0.21f)
        assertTrue(pulses.isEmpty())
        slider.update(0.22f)
        slider.update(0.26f)
        slider.reset(0.70f)
        slider.update(0.74f)
        assertEquals(3, pulses.size)
        assertTrue(pulses.zipWithNext().all { (first, second) -> second > first })
    }

    @Test fun steppedSliderEmitsOnlyTicksOnChangedValues() {
        var ticks = 0
        val slider = SliderHapticState(continuous = false, tick = { ticks++ }, texture = { error("Unexpected texture") })
        slider.reset(0.5f)
        slider.update(0.5f)
        slider.update(0.6f)
        slider.update(0.6f)
        slider.update(0.9f)
        assertEquals(2, ticks)
    }

    @Test fun springStartsSilentAndRespondsToDisplacementAndVelocity() {
        assertEquals(0f, springHapticScale(0f, 0f), 0f)
        val restingScale = springHapticScale(20f, 0f)
        assertTrue(restingScale > 0f)
        assertTrue(springHapticScale(50f, 0f) > restingScale)
        assertTrue(springHapticScale(20f, 200f) > restingScale)
        assertEquals(1f, springHapticScale(2_000f, 3_000f), 0f)
    }
}
