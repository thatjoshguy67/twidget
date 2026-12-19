package com.tjg.twidget.ui

import android.content.Context
import android.graphics.Canvas
import android.view.View
import com.tjg.twidget.R
import com.tjg.twidget.core.AppLocales
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.data.TwidgetWidgetSettings
import com.tjg.twidget.widget.FollowerHeroLayout
import com.tjg.twidget.widget.WidgetArtworkRenderer
import com.tjg.twidget.widget.WidgetStyle
import com.tjg.twidget.widget.followerChangeDescription

/** Widget font-axis fitting with a separate, grouped dashboard footer. */
internal class FollowerCountCardView(context: Context) : View(context) {
    private var hero: FollowerHeroLayout? = null
    private var fitted: FollowerHeroLayout.Layout? = null
    private var fittedWidth = 0
    private var fittedHeight = 0
    private var footerStart = 0

    fun bind(stats: ProfileStats, delta: Long?) {
        val settings = TwidgetWidgetSettings(tintAlpha = 255, tintColor = 0, logo = TwidgetStore.LOGO_X,
            tapAction = TwidgetStore.TAP_APP, accountUsername = stats.userName, colorMode = TwidgetStore.COLOR_MODE_SYSTEM,
            fontFamily = AppAppearance.font(context).displayFamily, language = AppLocales.applicationLocale().toLanguageTag(), style = WidgetStyle.MATERIAL)
        val (words, countWordCount) = WidgetArtworkRenderer.followerHeroWords(context, settings, stats, delta)
        footerStart = countWordCount
        hero = WidgetArtworkRenderer.followerHero(context, settings, words, countWordCount,
            context.getColor(R.color.oneui_text_primary), context.getColor(R.color.oneui_text_secondary),
            context.getColor(when { delta == null || delta == 0L -> R.color.oneui_text_secondary; delta < 0 -> R.color.metric_red; else -> R.color.dashboard_count_editorial_delta }))
        val change = settings.followerChangeDescription(context, stats, delta, AppLocales.applicationLocale())
        contentDescription = if (!stats.followersKnown) context.getString(R.string.milestone_unknown_followers)
            else listOfNotNull(words.take(countWordCount + 1).joinToString(" "), change).joinToString(". ")
        fitted = null
        invalidate()
    }

    internal fun fittedLayout(): FollowerHeroLayout.Layout? {
        val availableWidth = width - paddingLeft - paddingRight
        val availableHeight = height - paddingTop - paddingBottom
        if (availableWidth <= 1 || availableHeight <= 1) return null
        if (fitted == null || fittedWidth != availableWidth || fittedHeight != availableHeight) {
            fittedWidth = availableWidth
            fittedHeight = availableHeight
            fitted = hero?.fit(availableWidth.toFloat(), availableHeight.toFloat(),
                WidgetArtworkRenderer.wordSpacing(context, availableWidth.toFloat()), 4 * resources.displayMetrics.density, footerStart)
        }
        return fitted
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val layout = fittedLayout() ?: return
        val save = canvas.save()
        canvas.translate(paddingLeft.toFloat(), paddingTop.toFloat())
        hero?.draw(canvas, layout, 0f)
        canvas.restoreToCount(save)
    }
}
