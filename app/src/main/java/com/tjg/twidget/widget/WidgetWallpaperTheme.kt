package com.tjg.twidget.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.tjg.twidget.core.AppExecutors
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.data.TwidgetWidgetSettings

/** Below half opacity, more of the wallpaper than of the widget's own surface is behind the text. */
private const val SEE_THROUGH_ALPHA = 128

/**
 * What One UI itself uses on the current screen's wallpaper: 1 = dark, 0 = light. Other phones don't have these.
 * One of them isn't enough: on a medium wallpaper, home screen labels stay white with a shadow, and on the inner
 * screen of a foldable the status bar does too, while the navigation bar is already dark.
 */
private val ONE_UI_DARK_TEXT = listOf("need_dark_font", "need_dark_statusbar", "need_dark_navigationbar")

/** One UI looks at a new wallpaper only after announcing it. That took about half a second on a Galaxy Z Fold8 Ultra. */
private const val WALLPAPER_SETTLE_MS = 2_500L

/** The look that's readable on the wallpaper, or "System" if the phone doesn't say. */
internal fun wallpaperColorMode(darkText: List<Int>): String = when {
    darkText.isEmpty() -> TwidgetStore.COLOR_MODE_SYSTEM
    1 in darkText -> TwidgetStore.COLOR_MODE_LIGHT
    else -> TwidgetStore.COLOR_MODE_DARK
}

/**
 * These settings as the widget is drawn right now: on a see-through widget, "System" follows the wallpaper
 * instead of light/dark mode. Only for drawing: never save the result.
 */
internal fun TwidgetWidgetSettings.onWallpaper(context: Context, brief: Boolean): TwidgetWidgetSettings {
    val surface = if (brief) BriefWidgetDynamicBackground.surfaceColor(context, this, dark = false)
        else WidgetColors.resolve(context, this, dark = false).background
    if (colorMode != TwidgetStore.COLOR_MODE_SYSTEM || Color.alpha(surface) >= SEE_THROUGH_ALPHA) return this
    return copy(colorMode = wallpaperColorMode(ONE_UI_DARK_TEXT.mapNotNull { name ->
        runCatching { Settings.System.getInt(context.contentResolver, name) }.getOrNull()
    }))
}

/**
 * One UI tells its own widgets about a new wallpaper with this broadcast, also when a foldable switches to its other
 * screen. It reaches apps that aren't running.
 */
class WidgetWallpaperReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.sec.android.intent.action.WALLPAPER_CHANGED") return
        val result = goAsync()
        Handler(Looper.getMainLooper()).postDelayed({
            AppExecutors.execute(onRejected = { result.finish() }) {
                try {
                    TwidgetWidget.updateAll(context)
                    TwidgetBriefWidget.updateAll(context)
                } finally { result.finish() }
            }
        }, WALLPAPER_SETTLE_MS)
    }
}
