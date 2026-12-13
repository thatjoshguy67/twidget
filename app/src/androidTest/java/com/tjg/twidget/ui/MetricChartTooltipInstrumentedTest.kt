package com.tjg.twidget.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import com.tjg.twidget.main.DashboardCardType
import java.time.LocalDate
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MetricChartTooltipInstrumentedTest {
    @Test fun longLossTooltipsFitNarrowPlotsAndLargeText() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (fontScale in listOf(1f, 1.5f, 2f)) {
                val config = Configuration(instrumentation.targetContext.resources.configuration).apply { this.fontScale = fontScale }
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(config), R.style.Theme_Twidget)
                val density = context.resources.displayMetrics.density
                val dates = (20..26).map { LocalDate.of(2026, 11, it) }
                for (widthDp in listOf(180, 240, 284, 480)) {
                    val card = LayoutInflater.from(context).inflate(R.layout.metric_card_followers, null, false)
                    val frame = card.findViewById<FollowerTrendFrame>(R.id.follower_trend_frame)
                    val count = card.findViewById<TextView>(R.id.followers_value)
                    val detail = card.findViewById<TextView>(R.id.followers_delta)
                    card.findViewById<TextView>(R.id.metric_label).setText(R.string.unfollows)
                    val ranges = List(7) { "November ${19 + it}–${20 + it}, 2026" }
                    frame.bindLosses(dates, List(7) { 10L + it }, ranges, detail)
                    val width = (widthDp * density).roundToInt()
                    val height = (DashboardCardType.UNFOLLOWS.preferredHeightDp(context) * density).roundToInt()
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    fun render() {
                        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                        card.layout(0, 0, width, height)
                        card.draw(Canvas(bitmap))
                    }
                    try {
                        render()
                        for (index in listOf(0, 4, 5, 6)) {
                            val action = if (index == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE
                            val event = MotionEvent.obtain(0, 0, action, (index + .5f) * frame.width / 7, frame.height * .6f, 0)
                            try { frame.dispatchTouchEvent(event) } finally { event.recycle() }
                            render()
                            assertEquals("≈${10 + index}", count.text.toString())
                            assertEquals(ranges[index], detail.text.toString())
                            assertTrue(count.width > 0 && count.left >= 0 && count.right <= frame.width)
                            assertTrue(count.top >= 0 && count.bottom <= frame.height)
                        }
                    } finally { bitmap.recycle() }
                }
            }
        }
    }
}
