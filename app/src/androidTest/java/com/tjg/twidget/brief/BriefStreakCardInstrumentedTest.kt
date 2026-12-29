package com.tjg.twidget.brief

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import com.tjg.twidget.data.StreakSnapshot
import com.tjg.twidget.main.StreakCardFactory
import com.tjg.twidget.ui.CardValueTextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class BriefStreakCardInstrumentedTest {
    @Test fun expandedStreakKeepsCountAndWeekVisibleAcrossThemesAndWidths() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (night in listOf(false, true)) for (language in listOf("en", "fr", "de")) for (scale in listOf(1f, 1.4f)) {
                val config = Configuration(instrumentation.targetContext.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    setLocale(Locale.forLanguageTag(language))
                    fontScale = scale
                }
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(config), R.style.Theme_Twidget)
                val density = context.resources.displayMetrics.density
                val fixtures = listOf(
                    StreakSnapshot(12, true, null, longestStreak = 120),
                    StreakSnapshot(120, true, null, longestStreak = 120),
                    StreakSnapshot(0, false, null, lastKnownStreak = 42),
                    StreakSnapshot(12, false, null), StreakSnapshot(4, false, null), StreakSnapshot(0, false, null),
                    StreakSnapshot(0, false, null, activityComplete = true,
                        activityWindowStartAt = 1, activityCheckedAt = System.currentTimeMillis()),
                    StreakSnapshot(1, true, null, longestStreak = 120),
                    StreakSnapshot(12_345, true, null, longestStreak = 20_000))
                for (snapshot in fixtures) for (widthDp in listOf(399, 300)) {
                    val today = java.time.LocalDate.now()
                    val offset = if (snapshot.activeToday) 0 else 1
                    val active = (offset until minOf(7, offset + snapshot.streak))
                        .map { today.minusDays(it.toLong()).toString() }.toSet()
                    val card = StreakCardFactory.createBrief(context, snapshot.copy(activeDays = active))
                    val width = (widthDp * density).toInt()
                    repeat(2) {
                        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                        card.layout(0, 0, width, card.measuredHeight)
                    }
                    val value = card.findViewById<CardValueTextView>(R.id.followers_value)
                    val label = card.findViewById<TextView>(R.id.stat_detail)
                    val panel = card.findViewById<android.widget.LinearLayout>(R.id.dashboard_stat_context)
                    val week = panel.getChildAt(0) as android.view.ViewGroup
                    val unknown = snapshot.streak == 0 && !snapshot.activityComplete
                    assertEquals(if (unknown) snapshot.lastKnownStreak?.toString() ?: "—" else snapshot.streak.toString(), value.text.toString())
                    if (snapshot.lastKnownStreak != null) {
                        assertEquals(context.getString(R.string.streak_last_known), label.text.toString())
                    }
                    assertTrue("Count fits at $widthDp dp ($language)", value.paint.measureText(value.text.toString()) <= value.width + 1)
                    assertTrue(label.top >= value.bottom)
                    assertTrue(label.bottom <= card.height - card.paddingBottom)
                    assertTrue(panel.left >= value.right && panel.right <= card.width)
                    assertEquals(7, week.childCount)
                    for (i in 0..6) {
                        val column = week.getChildAt(i) as android.view.ViewGroup
                        val marker = column.getChildAt(0) as ImageView
                        assertNotNull(marker.drawable)
                        assertTrue(column.width > marker.paddingLeft + marker.paddingRight)
                        val status = when {
                            today.minusDays(6L - i).toString() in active -> R.string.streak_day_active
                            snapshot.activityComplete -> R.string.streak_day_inactive
                            else -> R.string.streak_day_unknown
                        }
                        assertTrue(marker.contentDescription.toString().endsWith(context.getString(status)))
                    }
                    assertTrue(card.contentDescription.toString().contains(label.text))
                    if (scale == 1f && language == "en" && ((snapshot.streak == 12 && snapshot.activeToday) || snapshot.streak == 4) && widthDp == 399) {
                        assertEquals((160 * density).roundToInt(), card.height)
                        val bitmap = Bitmap.createBitmap(width, card.height, Bitmap.Config.ARGB_8888)
                        card.draw(Canvas(bitmap))
                        File(context.getExternalFilesDir(null), "brief-streak-${snapshot.streak}-$night.png").outputStream().use {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                        bitmap.recycle()
                    }
                }
            }
        }
    }
}
