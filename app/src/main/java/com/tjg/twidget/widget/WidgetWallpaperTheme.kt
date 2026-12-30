package com.tjg.twidget.widget

import android.content.BroadcastReceiver
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.provider.Settings
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.data.TwidgetWidgetSettings
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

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
    1 in darkText -> TwidgetStore.COLOR_MODE_LIGHT
    0 in darkText -> TwidgetStore.COLOR_MODE_DARK
    // Treat missing and unknown vendor values alike. They aren't evidence of a dark wallpaper.
    else -> TwidgetStore.COLOR_MODE_SYSTEM
}

internal fun wallpaperThemeEligible(colorMode: String, surfaceAlpha: Int): Boolean =
    colorMode == TwidgetStore.COLOR_MODE_SYSTEM && surfaceAlpha < SEE_THROUGH_ALPHA

internal fun TwidgetWidgetSettings.followsWallpaper(context: Context, brief: Boolean): Boolean {
    if (colorMode != TwidgetStore.COLOR_MODE_SYSTEM) return false
    val surface = if (brief) BriefWidgetDynamicBackground.surfaceColor(context, this, dark = false)
        else WidgetColors.resolve(context, this, dark = false).background
    return wallpaperThemeEligible(colorMode, Color.alpha(surface))
}

/**
 * These settings as the widget is drawn right now: on a see-through widget, "System" follows the wallpaper
 * instead of light/dark mode. Only for drawing: never save the result.
 */
internal fun TwidgetWidgetSettings.onWallpaper(context: Context, brief: Boolean): TwidgetWidgetSettings {
    if (!followsWallpaper(context, brief)) return this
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
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        if (WidgetWallpaperWorker.targets(app, manager).isEmpty()) return

        // Keep the broadcast alive only until WorkManager persists the request,
        // not through the settle delay, a network queue, or bitmap rendering.
        val result = goAsync()
        try {
            val operation = WorkManager.getInstance(app).enqueueUniqueWork(
                WidgetWallpaperWorker.WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequest.Builder(WidgetWallpaperWorker::class.java)
                    .setInitialDelay(WALLPAPER_SETTLE_MS, TimeUnit.MILLISECONDS)
                    .build(),
            )
            operation.result.addListener({ result.finish() }, Executor { it.run() })
        } catch (failure: RuntimeException) {
            Log.w("WidgetWallpaper", "Could not enqueue wallpaper redraw", failure)
            result.finish()
        }
    }
}

/** One local, cancellable appearance pass after the last wallpaper or fold event. */
class WidgetWallpaperWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val context = applicationContext
        val manager = AppWidgetManager.getInstance(context)
        for ((id, brief) in targets(context, manager)) {
            if (isStopped) break
            // Never refresh an account, rebuild a Brief, warm avatars, or touch a lock screen.
            // A replaced worker must not publish the bitmap it was still rendering.
            if (brief) TwidgetBriefWidget.updateWidget(context, manager, id, wallpaperOnly = true) { !isStopped }
            else TwidgetWidget.updateWidget(context, manager, id, wallpaperOnly = true) { !isStopped }
        }
        return Result.success()
    }

    companion object {
        internal const val WORK_NAME = "twidget_wallpaper_appearance"

        internal fun targets(context: Context, manager: AppWidgetManager): List<Pair<Int, Boolean>> =
            listOf(com.tjg.twidget.TwidgetWidget::class.java to false, TwidgetBriefWidget::class.java to true)
                .flatMap { (provider, brief) ->
                    manager.getAppWidgetIds(ComponentName(context, provider)).asIterable().mapNotNull { id ->
                        val settings = TwidgetStore.widgetSettings(context, id)
                        val effective = if (brief) BriefWidgetDynamicBackground.effectiveSettings(settings) else settings
                        if (effective.followsWallpaper(context, brief)) id to brief else null
                    }
                }
    }
}
