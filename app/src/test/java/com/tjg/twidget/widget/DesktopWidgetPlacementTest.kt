package com.tjg.twidget.widget

import android.appwidget.AppWidgetManager
import com.tjg.twidget.ui.DesktopWindowPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopWidgetPlacementTest {
    private val configure = AppWidgetManager.ACTION_APPWIDGET_CONFIGURE

    @Test fun fullscreenLauncherUsesTheDexDisplayEvenWithoutACaption() {
        val external = DesktopWindowPolicy.isDexDisplay(11, 0x20000, dexEnabled = false)
        val standalone = DesktopWindowPolicy.isDexDisplay(0, 0, dexEnabled = true)
        for (dex in listOf(external, standalone)) {
            assertTrue(DesktopWidgetPlacement.needsWindow(configure, 42, dex, multiWindow = false, popOver = false))
        }
    }

    @Test fun normalDisplaysNeverRelaunchTheEditor() {
        for (display in listOf(0, 1)) {
            val ordinary = DesktopWindowPolicy.isDexDisplay(display, 8, dexEnabled = false)
            assertFalse(DesktopWidgetPlacement.needsWindow(configure, 42, ordinary, multiWindow = false, popOver = false))
        }
    }

    @Test fun existingWindowsAndInternalSettingsStayInPlace() {
        assertFalse(DesktopWidgetPlacement.needsWindow(configure, 42, dex = true, multiWindow = true, popOver = false))
        assertFalse(DesktopWidgetPlacement.needsWindow(configure, 42, dex = true, multiWindow = false, popOver = true))
        assertFalse(DesktopWidgetPlacement.needsWindow(null, 42, dex = true, multiWindow = false, popOver = false))
        assertFalse(DesktopWidgetPlacement.needsWindow(configure, 0, dex = true, multiWindow = false, popOver = false))
    }
}
