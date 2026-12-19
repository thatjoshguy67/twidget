package com.tjg.twidget.main

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import com.tjg.twidget.core.AppLocales
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.AppAppearance
import com.tjg.twidget.ui.DashboardCardDesign
import com.tjg.twidget.ui.FollowerCountCardView
import com.tjg.twidget.ui.metricLabelColor
import com.tjg.twidget.widget.WidgetArtworkRenderer
import com.tjg.twidget.widget.WidgetPreviews
import com.tjg.twidget.widget.WidgetStyle
import com.tjg.twidget.widget.followerDescription
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FollowerCountWidgetParityInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val base get() = instrumentation.targetContext
    private fun context(dark: Boolean): Context = ContextThemeWrapper(base.createConfigurationContext(
        Configuration(base.resources.configuration).apply {
            densityDpi = 160
            fontScale = 1f
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }), R.style.Theme_Twidget)

    private fun draw(card: View, width: Int, height: Int): Bitmap {
        DashboardCardDesign.apply(card, height, width)
        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        card.layout(0, 0, width, height)
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { card.draw(Canvas(it)) }
    }

    @Test fun followerDescriptionsRespectWidgetLanguagePrivacyAndHiddenDeltas() {
        val settings = WidgetPreviews.settings(WidgetStyle.MATERIAL).copy(
            language = "fr", tapAction = TwidgetStore.TAP_APP, showDelta = true)
        val stats = ProfileStats("Test", "example", 42, 1, 1, 1)
        val home = settings.followerDescription(base, stats, 3L, "example")
        assertTrue(home, home.contains("@example") && home.contains("42 abonnés"))
        assertTrue(home, home.contains("+3") && home.contains("Ouvrir Twidget"))
        val locked = settings.followerDescription(base, stats, 3L)
        assertFalse(locked, locked.contains("example"))
        assertTrue(locked, locked.contains("Paramètres du widget"))
        val hidden = settings.copy(showDelta = false).followerDescription(base, stats, 3L, "example")
        assertFalse(hidden, hidden.contains("+3"))
        val unknown = settings.followerDescription(base, stats.copy(followersKnown = false), 3L)
        assertFalse(unknown, unknown.contains("42") || unknown.contains("+3"))
        assertTrue(unknown, unknown.contains("indisponible"))
    }

    @Test fun pendingAndZeroChangesAreDistinctOnBothSurfaces() {
        instrumentation.runOnMainSync {
            val themed = context(false)
            val stats = ProfileStats("Test", "example", 42, 1, 1, 1)
            val settings = WidgetPreviews.settings(WidgetStyle.MATERIAL).copy(
                language = AppLocales.applicationLocale().toLanguageTag(), showDelta = true)
            for (delta in listOf(null, 0L)) {
                val expected = if (delta == null) themed.getString(R.string.comparison_pending)
                    else themed.getString(R.string.followers_net_today, TwidgetStore.signedNumber(0))
                val card = FollowerCountCard.create(themed, stats, delta, 1)
                assertTrue(card.contentDescription.toString(), card.contentDescription.contains(expected))
                assertTrue(settings.followerDescription(themed, stats, delta).contains(expected))
            }
        }
    }

    @Test fun sharedMetricColoursResolveInBothThemes() {
        for (dark in listOf(true, false)) {
            val themed = context(dark)
            assertEquals(themed.getColor(R.color.dashboard_count_delta), themed.getColor(R.color.dashboard_count_editorial_delta))
            assertEquals(themed.getColor(R.color.interaction_reposts_color), themed.getColor(R.color.compare_reposts_color))
            val accents = listOf(R.color.interaction_likes_color, R.color.interaction_reposts_color,
                R.color.interaction_replies_color, R.color.interaction_quotes_color, R.color.interaction_original_color,
                R.color.interaction_following_color, R.color.compare_views_color, R.color.twidget_blue, R.color.metric_red)
            assertEquals(accents.size, accents.map { themed.getColor(it) }.distinct().size)
            for (id in accents) {
                val label = themed.metricLabelColor(themed.getColor(id))
                assertTrue("Readable ${themed.resources.getResourceEntryName(id)}, dark=$dark",
                    ColorUtils.calculateContrast(label, themed.getColor(R.color.oneui_card_bg)) >= 4.5)
            }
        }
    }

    @Test fun bothSpansUseTheFlexWidgetVariantAcrossAppFontsWithoutAnAccountFooter() {
        val originalFont = AppAppearance.font(base)
        try {
            instrumentation.runOnMainSync {
                for (font in AppAppearance.Font.entries) {
                    AppAppearance.setFont(base, font)
                    for (dark in listOf(false, true)) {
                        val context = context(dark)
                        val family = if (font == AppAppearance.Font.ONE_UI_SANS_FLEX) TwidgetStore.FONT_ONE_UI_SANS_FLEX
                            else TwidgetStore.FONT_GOOGLE_SANS_FLEX
                        val settings = WidgetPreviews.settings(WidgetStyle.MATERIAL).copy(fontFamily = family,
                            language = AppLocales.applicationLocale().toLanguageTag(), showDelta = true)
                        for (count in listOf(116L, 8079L, 999_999_999L)) {
                            val stats = ProfileStats("Test", "not_in_the_card", count, 1, 1, 1)
                            val card = FollowerCountCard.create(context, stats, 21, 1) as FollowerCountCardView
                            card.background = null
                            for ((width, height) in listOf(148 to 160, 320 to 160, 640 to 160)) {
                                val actual = draw(card, width, height)
                                val expected = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                val (words, countWordCount) = WidgetArtworkRenderer.followerHeroWords(context, settings, stats, 21)
                                val hero = WidgetArtworkRenderer.followerHero(context, settings, words, countWordCount,
                                    context.getColor(R.color.oneui_text_primary), context.getColor(R.color.oneui_text_secondary),
                                    context.getColor(R.color.dashboard_count_editorial_delta))
                                // The dashboard groups the footer and uses 18dp insets at this test's mdpi density.
                                val inset = 18f
                                val availableWidth = width - 2 * inset
                                val availableHeight = height - 2 * inset
                                val layout = hero.fit(availableWidth, availableHeight,
                                    WidgetArtworkRenderer.wordSpacing(context, availableWidth), 4f, footerStart = countWordCount)
                                hero.draw(Canvas(expected), layout, inset)
                                assertTrue("Card must use the widget's actual layout and font axes: $font/$dark/$count/$width", actual.sameAs(expected))
                                val fitted = requireNotNull(card.fittedLayout())
                                assertSame("A stable frame reuses its fitted runs", fitted, card.fittedLayout())
                                assertTrue(fitted.bounds.all { it.width() <= availableWidth })
                                assertTrue(fitted.height <= availableHeight)
                                assertEquals(words, fitted.lines.flatten().map { it.text })
                                assertFalse(card.contentDescription.toString().contains(stats.userName))
                                actual.recycle(); expected.recycle()
                            }
                        }
                    }
                }
            }
        } finally {
            instrumentation.runOnMainSync { AppAppearance.setFont(base, originalFont) }
        }
    }

    @Test fun redrawAfterUpdatesAndResizeKeepsTheCompleteComposition() {
        instrumentation.runOnMainSync {
            val context = context(true)
            val stats = ProfileStats("Test", "hidden_handle", 8079, 1, 1, 1)
            val card = FollowerCountCard.create(context, stats, 5, 1) as FollowerCountCardView
            val sheet = Bitmap.createBitmap(1032, 416, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet).apply { drawColor(Color.rgb(40, 40, 40)) }
            val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 12f }
            for ((index, width) in listOf(148, 320, 500).withIndex()) {
                val image = draw(card, width, 160)
                val x = listOf(12f, 172f, 504f)[index]
                canvas.drawText("${width}dp", x, 20f, label)
                canvas.drawBitmap(image, x, 28f, null)
                image.recycle()
            }
            val prior = card.fittedLayout()
            assertSame(card, FollowerCountCard.create(context, stats.copy(followersCount = 116), -3, 2, card))
            draw(card, 500, 160).also { canvas.drawBitmap(it, 12f, 220f, null); it.recycle() }
            assertNotSame(prior, card.fittedLayout())
            assertTrue(card.contentDescription.toString().contains("-3"))
            FollowerCountCard.create(context, stats.copy(followersKnown = false), 5, 1, card)
            draw(card, 320, 160).also { it.recycle() }
            assertEquals(listOf("—", context.getString(R.string.followers)), card.fittedLayout()!!.lines.flatten().map { it.text })
            assertFalse(card.contentDescription.toString().contains("+5"))
            File(base.cacheDir, "follower-count-card-widget-layout.png").outputStream().use {
                sheet.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            sheet.recycle()
        }
    }
}
