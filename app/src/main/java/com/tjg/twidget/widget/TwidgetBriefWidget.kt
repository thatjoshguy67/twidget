package com.tjg.twidget.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.tjg.twidget.R
import com.tjg.twidget.brief.BriefEngine
import com.tjg.twidget.brief.BriefStrings
import com.tjg.twidget.brief.BriefSettingsStore
import com.tjg.twidget.brief.BriefStore
import com.tjg.twidget.brief.TwidgetBriefActivity
import com.tjg.twidget.core.AppExecutors
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.data.TwidgetWidgetSettings
import com.tjg.twidget.followers.TopFollowersStore
import com.tjg.twidget.ui.ProfileImageLoader
import com.tjg.twidget.ui.TwidgetFonts

/** One Brief provider, built on the same RemoteViews surface path as Followers. */
class TwidgetBriefWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        BriefSettingsStore.setEnabled(context, true)
        ids.forEach { updateWidget(context, manager, it) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        updateWidget(context, manager, id)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) { BriefWidgetAppearanceSchedule.schedule(context) }
    override fun onDisabled(context: Context) { BriefWidgetAppearanceSchedule.cancel(context) }

    companion object {
        private const val BITMAP_BUDGET = 8_000_000L

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, TwidgetBriefWidget::class.java))
                .forEach { updateWidget(context, manager, it) }
        }

        fun updateWidget(
            context: Context, manager: AppWidgetManager, id: Int,
            wallpaperOnly: Boolean = false, shouldPublish: () -> Boolean = { true },
        ) {
            val storedSettings = TwidgetStore.widgetSettings(context, id)
            val effectiveSettings = BriefWidgetDynamicBackground.effectiveSettings(storedSettings)
            if (wallpaperOnly && !effectiveSettings.followsWallpaper(context, brief = true)) return
            val settings = effectiveSettings.onWallpaper(context, brief = true)
            val account = TwidgetStore.settings(context).username
            val snapshot = if (account.isBlank()) null else if (wallpaperOnly) BriefStore.read(context, account)
                else BriefEngine.rebuild(context, account)
            val options = manager.getAppWidgetOptions(id)
            val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 352
            val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).takeIf { it > 0 } ?: 175
            val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val width = if (!TwidgetFonts.hasSystemOneUiSans && landscape) {
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH).takeIf { it > 0 } ?: minWidth
            } else minWidth
            val height = if (!TwidgetFonts.hasSystemOneUiSans && !landscape) {
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: minHeight
            } else minHeight

            val celebration = if (wallpaperOnly) null
                else com.tjg.twidget.main.MilestoneCelebration.widgetTrigger(context, account, id)
            val views = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !TwidgetFonts.hasSystemOneUiSans) {
                responsiveViews(context, id, options, width, height, account, snapshot, celebration?.show == true, settings)
            } else {
                createViews(context, id, width, height, account, snapshot, celebration?.show == true, settings)
            }
            if (!shouldPublish() || !widgetSizeOptionsMatch(options, manager.getAppWidgetOptions(id))) return
            if (wallpaperOnly && (TwidgetStore.widgetSettings(context, id) != storedSettings ||
                    effectiveSettings.onWallpaper(context, brief = true) != settings ||
                    TwidgetStore.settings(context).username != account)) return
            manager.updateAppWidget(id, views)
            if (!wallpaperOnly) {
                celebration?.let { com.tjg.twidget.main.MilestoneCelebration.recordWidgetTrigger(context, it) }
                BriefWidgetAppearanceSchedule.schedule(context)
                warmAvatars(context, manager, id, account)
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun responsiveViews(
            context: Context,
            id: Int,
            options: Bundle,
            currentWidth: Int,
            currentHeight: Int,
            account: String,
            snapshot: com.tjg.twidget.brief.BriefSnapshot?,
            celebrate: Boolean,
            settings: TwidgetWidgetSettings,
        ): RemoteViews {
            val views = linkedMapOf<SizeF, RemoteViews>()
            var bytes = 0L
            val variants = widgetArtworkVariants(settings)
            val budget = remoteViewsBitmapBudget(context, BITMAP_BUDGET)
            fun add(key: SizeF, width: Int, height: Int) {
                val textureCost = if (BriefWidgetDynamicBackground.enabled(settings)) BriefWidgetDynamicBackground.bytes(
                    dp(context, width), dp(context, height), BriefWidgetDynamicBackground.budget(budget, variants)) * variants else 0L
                val cost = dp(context, width).toLong() * dp(context, height).toLong() * 4L * variants + textureCost
                if (bytes + cost > budget || views.containsKey(key)) return
                views[key] = createViews(context, id, width, height, account, snapshot, celebrate, settings)
                bytes += cost
            }
            widgetSizes(options)
                .sortedBy { kotlin.math.abs(it.width - currentWidth) + kotlin.math.abs(it.height - currentHeight) }
                .forEach { size -> add(size, size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)) }
            // Launchers that provide exact sizes must not select a mismatched
            // breakpoint bitmap in between resize updates.
            if (views.isEmpty()) {
                add(SizeF(110f, 40f), 162, 76)
                add(SizeF(231f, 40f), 352, 76)
                add(SizeF(110f, 111f), 162, 176)
                add(SizeF(231f, 111f), 352, 175)
            }
            if (views.isEmpty()) views[SizeF(currentWidth.toFloat(), currentHeight.toFloat())] =
                createViews(context, id, currentWidth, currentHeight, account, snapshot, celebrate, settings)
            return RemoteViews(views)
        }

        internal fun createViews(
            context: Context,
            id: Int,
            width: Int,
            height: Int,
            account: String,
            snapshot: com.tjg.twidget.brief.BriefSnapshot?,
            celebrate: Boolean = com.tjg.twidget.main.MilestoneCelebration.forceEnabled(context),
            settings: TwidgetWidgetSettings = BriefWidgetDynamicBackground.effectiveSettings(TwidgetStore.widgetSettings(context, id))
                .onWallpaper(context, brief = true),
        ): RemoteViews {
            val oneRow = height <= 110
            val localizedContext = com.tjg.twidget.core.AppLocales.wrap(context, settings.language)
            val strings = BriefStrings.from(context, settings.language)
            val presentation = BriefStore.presentation(context, account, snapshot, strings)
            val summary = presentation?.summary()
            val dark = isDark(context, settings.colorMode)
            val backgroundColor = BriefWidgetDynamicBackground.surfaceColor(context, settings, dark)
            val dynamic = BriefWidgetDynamicBackground.enabled(settings)
            val frames = BriefWidgetDynamicBackground.frameCount()
            val now = java.time.ZonedDateTime.now()
            val layout = if (dynamic) R.layout.widget_brief_dynamic_static
                else if (oneRow) R.layout.widget_brief_pill else R.layout.widget_brief_card
            return RemoteViews(context.packageName, layout).apply {
                setInt(android.R.id.background, "setBackgroundResource",
                    if (Build.VERSION.SDK_INT >= 31) R.drawable.widget_brief_host_surface
                    else if (settings.style == WidgetStyle.MATERIAL) R.drawable.widget_material_surface
                    else if (oneRow) R.drawable.widget_brief_pill_surface else R.drawable.widget_brief_card_surface)
                // The host clips and blurs this surface using its current corner mask.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setWidgetBackgroundTint(context, settings) { backgroundDark ->
                        BriefWidgetDynamicBackground.surfaceColor(context, settings, backgroundDark)
                    }
                } else {
                    setInt(android.R.id.background, "setBackgroundColor", Color.TRANSPARENT)
                }
                val totalBudget = remoteViewsBitmapBudget(context, BITMAP_BUDGET)
                val variants = widgetArtworkVariants(settings)
                val textureBudget = if (dynamic) BriefWidgetDynamicBackground.budget(totalBudget, variants) else 0L
                val textureBytes = if (dynamic) BriefWidgetDynamicBackground.bytes(dp(context, width), dp(context, height), textureBudget, frames) else 0L
                if (dynamic) repeat(frames) { frame ->
                    setWidgetArtwork(BriefWidgetDynamicBackground.frameIds[frame], settings) { backgroundDark ->
                        BriefWidgetDynamicBackground.render(context, settings, dp(context, width), dp(context, height),
                            backgroundDark, frame / 4f, textureBudget / frames,
                            background = if (Build.VERSION.SDK_INT < 31) backgroundColor else null, now = now,
                            clipToSurface = Build.VERSION.SDK_INT < 31)
                    }
                }
                val artworkBudget = (totalBudget / variants - textureBytes).coerceAtLeast(4L)
                setWidgetArtwork(R.id.brief_widget_artwork, settings) { artworkDark ->
                    BriefWidgetArtworkRenderer.render(
                        context = localizedContext,
                        strings = strings,
                        widthPx = dp(context, width),
                        heightPx = dp(context, height),
                        account = account,
                        snapshot = snapshot,
                        dark = artworkDark,
                        fontFamily = settings.fontFamily,
                        style = settings.style,
                        background = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && !dynamic) backgroundColor else null,
                        bitmapBudgetBytes = artworkBudget,
                    )
                }
                removeAllViews(R.id.widget_celebration_host)
                if (celebrate && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    addView(R.id.widget_celebration_host, RemoteViews(context.packageName, R.layout.widget_celebration).apply {
                        setBoolean(R.id.widget_celebration_effect, "setEnabled", true)
                    })
                }
                setContentDescription(
                    android.R.id.background,
                    if (summary == null) com.tjg.twidget.brief.BriefHomeCardCopy.empty(localizedContext)
                        .let { "${it.title}. ${it.body}" }
                    else summary.title + ". " + com.tjg.twidget.brief.BriefHomeCardCopy.description(localizedContext,
                        presentation.heroType, com.tjg.twidget.data.DailyStreakStore.snapshot(context, account)),
                )
                if (account.isNotBlank()) {
                    setOnClickPendingIntent(
                        android.R.id.background,
                        PendingIntent.getActivity(
                            context,
                            9321 + id,
                            TwidgetBriefActivity.intent(context, account),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        ),
                    )
                }
            }
        }

        private fun warmAvatars(context: Context, manager: AppWidgetManager, id: Int, account: String) {
            val urls = listOf(
                TwidgetStore.currentStats(context, account).profileImage,
                TopFollowersStore.read(context, account).top.firstOrNull()?.avatarUrl.orEmpty(),
            ).filter(String::isNotBlank).distinct()
            val missing = urls.filter { !ProfileImageLoader.hasCachedImage(context, it) }
            if (missing.isEmpty()) return
            AppExecutors.execute {
                var changed = false
                missing.forEach { changed = ProfileImageLoader.downloadToCache(context, it) != null || changed }
                if (changed) updateWidget(context, manager, id)
            }
        }

        @Suppress("DEPRECATION")
        private fun widgetSizes(options: Bundle): List<SizeF> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java).orEmpty()
            } else options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES).orEmpty()

        private fun dp(context: Context, value: Int): Int =
            (value * context.resources.displayMetrics.density).toInt()

        private fun isDark(context: Context, colorMode: String): Boolean = widgetUsesDarkTheme(colorMode)
    }
}
