package com.tjg.twidget.widget

import com.tjg.twidget.data.TwidgetStore.COLOR_MODE_DARK
import com.tjg.twidget.data.TwidgetStore.COLOR_MODE_LIGHT
import com.tjg.twidget.data.TwidgetStore.COLOR_MODE_SYSTEM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetWallpaperThemeTest {
    @Test fun darkWallpapersGetTheDarkLook() {
        assertEquals(COLOR_MODE_DARK, wallpaperColorMode(listOf(0, 0, 0)))
        assertEquals(COLOR_MODE_DARK, wallpaperColorMode(listOf(0)))
    }

    @Test fun lightAndMediumWallpapersGetTheLightLook() {
        assertEquals(COLOR_MODE_LIGHT, wallpaperColorMode(listOf(1, 1, 1)))
        assertEquals(COLOR_MODE_LIGHT, wallpaperColorMode(listOf(0, 1, 1)))
        assertEquals(COLOR_MODE_LIGHT, wallpaperColorMode(listOf(0, 0, 1)))
    }

    @Test fun otherPhonesKeepFollowingTheSystem() {
        assertEquals(COLOR_MODE_SYSTEM, wallpaperColorMode(emptyList()))
    }

    @Test fun unexpectedVendorValuesAreNotTreatedAsDarkWallpaper() {
        assertEquals(COLOR_MODE_SYSTEM, wallpaperColorMode(listOf(-1, 2, 255)))
        assertEquals(COLOR_MODE_DARK, wallpaperColorMode(listOf(-1, 0, 2)))
        assertEquals(COLOR_MODE_LIGHT, wallpaperColorMode(listOf(255, 1, -1)))
    }

    @Test fun onlyTranslucentSystemWidgetsAreEligible() {
        assertTrue(wallpaperThemeEligible(COLOR_MODE_SYSTEM, 38))
        assertTrue(wallpaperThemeEligible(COLOR_MODE_SYSTEM, 102))
        assertTrue(wallpaperThemeEligible(COLOR_MODE_SYSTEM, 127))
        assertFalse(wallpaperThemeEligible(COLOR_MODE_SYSTEM, 128))
        assertFalse(wallpaperThemeEligible(COLOR_MODE_SYSTEM, 240))
        assertFalse(wallpaperThemeEligible(COLOR_MODE_LIGHT, 38))
        assertFalse(wallpaperThemeEligible(COLOR_MODE_DARK, 38))
    }
}
