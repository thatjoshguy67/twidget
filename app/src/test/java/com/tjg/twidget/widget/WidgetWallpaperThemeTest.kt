package com.tjg.twidget.widget

import com.tjg.twidget.data.TwidgetStore.COLOR_MODE_DARK
import com.tjg.twidget.data.TwidgetStore.COLOR_MODE_LIGHT
import com.tjg.twidget.data.TwidgetStore.COLOR_MODE_SYSTEM
import org.junit.Assert.assertEquals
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
}
