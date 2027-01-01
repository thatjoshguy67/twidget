package com.tjg.twidget.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopCaptionTest {
    @Test fun ordinaryScreensAndSplitScreenNeverOptInBySizeOrMultiWindowAlone() {
        assertFalse(DesktopWindowPolicy.matches(0, 0, dexEnabled = false, multiWindow = false, popOver = false))
        assertFalse(DesktopWindowPolicy.matches(0, 0, dexEnabled = false, multiWindow = true, popOver = false))
        assertFalse(DesktopWindowPolicy.matches(1, 8, dexEnabled = false, multiWindow = true, popOver = false))
    }

    @Test fun onlyTheWindowOnTheDexDisplayUsesItsCaption() {
        val dexHost = 0x20000
        assertTrue(DesktopWindowPolicy.matches(8, dexHost, dexEnabled = false, multiWindow = true, popOver = false))
        assertFalse(DesktopWindowPolicy.matches(0, dexHost, dexEnabled = false, multiWindow = true, popOver = false))
        assertFalse(DesktopWindowPolicy.matches(8, dexHost, dexEnabled = true, multiWindow = true, popOver = true))
        assertFalse(DesktopWindowPolicy.matches(8, dexHost, dexEnabled = true, multiWindow = false, popOver = false))
    }

    @Test fun standaloneDexOnATabletCanUseAWindowHeaderWithoutAnExternalMonitor() {
        assertTrue(DesktopWindowPolicy.matches(0, 0, dexEnabled = true, multiWindow = true, popOver = false))
        assertFalse(DesktopWindowPolicy.matches(0, 0, dexEnabled = true, multiWindow = true, popOver = true))
    }

    @Test fun dexControlsOnlyInsetThePartOverlappingTheCentredToolbar() {
        // 1384px window, 80px rail, a centred 1200px dashboard and 136px of controls.
        val toolbar = CaptionSpan(132, 1332)
        assertEquals(CaptionSpan(132, 1248),
            toolbar.availableSpace(listOf(CaptionSpan(1248, 1384)), 320))
        assertEquals(toolbar, toolbar.availableSpace(listOf(CaptionSpan(1350, 1486)), 320))
    }

    @Test fun handlesButtonsOnBothEdgesAndOverlappingBoundsInAnyOrder() {
        val controls = listOf(CaptionSpan(880, 1024), CaptionSpan(40, 96), CaptionSpan(0, 60))
        assertEquals(CaptionSpan(96, 880), CaptionSpan(0, 1024).availableSpace(controls, 320))
    }

    @Test fun choosesTheWidestUninterruptedSpace() {
        val controls = listOf(CaptionSpan(400, 450), CaptionSpan(1100, 1200))
        assertEquals(CaptionSpan(450, 1100), CaptionSpan(0, 1200).availableSpace(controls, 320))
    }

    @Test fun missingBoundsOrTooLittleSpaceKeepTheFullTopInset() {
        val toolbar = CaptionSpan(0, 455)
        assertNull(toolbar.availableSpace(emptyList(), 320))
        assertNull(toolbar.availableSpace(listOf(CaptionSpan(319, 455)), 320))
        assertNull(toolbar.availableSpace(listOf(toolbar), 320))
        assertEquals(CaptionSpan(0, 320), toolbar.availableSpace(listOf(CaptionSpan(320, 455)), 320))
    }
}
