package com.tjg.twidget.main

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.MotionEvent
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import com.tjg.twidget.data.HistorySample
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.DashboardRecyclerView
import com.tjg.twidget.ui.DashboardCardDesign
import com.tjg.twidget.ui.FollowerTrendFrame
import com.tjg.twidget.ui.FollowerTrendPlot
import com.tjg.twidget.ui.MetricChartView
import com.tjg.twidget.ui.TwidgetFonts
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class FollowerTrendInstrumentedTest {
    private fun tap(target: View, day: Int) {
        val now = android.os.SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now, action, (day * target.width / 6f).coerceAtMost(target.width - 1f),
                target.height * .6f, 0)
            try { target.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    @Test fun brandGradientSpansTheStrokeOnFlatWeeks() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val chart = MetricChartView(context)
            val width = (320 * context.resources.displayMetrics.density).roundToInt()
            val height = width / 3
            chart.setTrend(List(7) {
                FollowerTrendPlot.Day("$it", if (it == 2) null else 8084L, false, "8,084")
            }, losses = false)
            chart.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            chart.layout(0, 0, width, height)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            chart.draw(Canvas(bitmap))
            val stroke = (0 until height).map { bitmap.getPixel(width / 2, it) }
                .filter { Color.alpha(it) > 200 && Color.blue(it) - Color.red(it) > 70 }
            assertTrue("Visible blue stroke", stroke.size >= 2)
            assertTrue("Lighter at the bottom", Color.red(stroke.last()) - Color.red(stroke.first()) > 30)
            assertTrue("Saturated blue at the top", Color.blue(stroke.first()) > 236)
            val inset = 8f * context.resources.displayMetrics.density
            assertEquals(inset, chart.trendPointX(0), 1f)
            assertEquals(width - inset, chart.trendPointX(6), 1f)
            val fillX = width * 4 / 7
            val shade = (0 until height).filter { y ->
                val pixel = bitmap.getPixel(fillX, y)
                Color.alpha(pixel) in 12..100 && Color.blue(pixel) - Color.red(pixel) > 70
            }
            assertTrue("Blue shading extends below the line", shade.size > height / 12)
            val upper = shade[shade.size / 4]
            val lower = shade[shade.size * 3 / 4]
            assertTrue("Shading begins near the plot edge", Color.alpha(bitmap.getPixel(inset.toInt() + 2, upper)) > 12)
            assertTrue("Shading fades towards the baseline",
                Color.alpha(bitmap.getPixel(fillX, upper)) > Color.alpha(bitmap.getPixel(fillX, lower)) + 15)
            assertEquals("Fill stops at the last point before a gap", 0,
                Color.alpha(bitmap.getPixel(width / 4, upper)))
            bitmap.recycle()
        }
    }

    @Test fun sideGraphChangesItsWholePaletteWhenReusedInEitherTheme() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val base = instrumentation.targetContext
            for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val config = Configuration(base.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
                }
                val context = ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_Twidget)
                assertEquals(context.getColor(R.color.interaction_likes_color), context.getColor(R.color.compare_likes_color))
                val chart = MetricChartView(context)
                val density = context.resources.displayMetrics.density
                val w = (192 * density).roundToInt()
                val h = (140 * density).roundToInt()
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                val types = listOf(DashboardCardType.POSTS, DashboardCardType.LIKES,
                    DashboardCardType.FOLLOWING, DashboardCardType.AVG_VIEWS)
                assertEquals(types.size, types.map { context.getColor(it.trendColor) }.distinct().size)
                for (type in types) {
                    val accent = context.getColor(type.trendColor)
                    chart.seriesColor = accent
                    chart.setOptionalSeries(listOf(2L, 5L, 8L, 8L, 8L, 6L, 2L).mapIndexed { i, n -> "$i" to n })
                    chart.showSideTrend()
                    chart.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                    chart.layout(0, 0, w, h)
                    bitmap.eraseColor(Color.TRANSPARENT)
                    chart.draw(canvas)
                    fun column(x: Int) = (0 until h).map { bitmap.getPixel(x, it) }
                    assertTrue("$type stroke", accent in column(w / 2))
                    assertTrue("$type marker", accent in column(chart.trendPointX(6).toInt()))
                    tap(chart, 3)
                    chart.draw(canvas)
                    // Sample the padding above and below the number, stopping before the dotted guide.
                    val pill = column(w / 2).takeWhile { Color.alpha(it) > 240 }
                    assertTrue("$type selected value", pill.size > 12 * density)
                    val tint = com.tjg.twidget.ui.followerCalloutColor(accent)
                    for (channel in listOf<(Int) -> Int>(Color::red, Color::green, Color::blue)) {
                        assertEquals("$type callout tint", channel(tint).toFloat(), channel(pill.first()).toFloat(), 2f)
                    }
                    assertTrue("$type callout fades to a lighter tint",
                        Color.luminance(pill.last()) > Color.luminance(pill.first()) + .025f)
                }
                bitmap.recycle()
            }
        }
    }

    @Test fun tappedEstimateReturnsToLatestOnTheDashboard() = withDashboardTestLayout { context ->
        com.tjg.twidget.data.TwidgetStore.saveDashboardCards(context, listOf("followers"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val restored = CountDownLatch(1)
            lateinit var frame: FollowerTrendFrame
            lateinit var count: TextView
            lateinit var delta: TextView
            scenario.onActivity { activity ->
                frame = activity.findViewById(R.id.follower_trend_frame)
                count = frame.findViewById(R.id.followers_value)
                delta = activity.findViewById(R.id.followers_delta)
                val days = (7..13).map { LocalDate.of(2026, 12, it) }
                val samples = days.mapIndexed { i, day -> HistorySample(day.toString(), 100L + i, 0, 0, 0, 0, estimated = i == 1) }
                frame.bind(samples, days, List(7) { null }, List(7) { null }, delta, null, "--")
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertEquals("106", count.text.toString())
                assertTrue(delta.text.isEmpty())
                tap(frame, 1)
                assertEquals("≈101", count.text.toString())
                assertTrue(delta.text.isNotEmpty())
                count.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: android.text.Editable?) {
                        if (s.toString() == "106") restored.countDown()
                    }
                })
            }
            assertTrue("Selection returns to latest", restored.await(4, TimeUnit.SECONDS))
            scenario.onActivity { assertTrue(delta.text.isEmpty()) }
        }
    }

    @Test fun slidingTracksDaysUntilReleaseAndLeavesCardGesturesAlone() = withDashboardTestLayout { context ->
        TwidgetStore.saveDashboardCards(context, listOf("followers") + TwidgetStore.DEFAULT_DASHBOARD_CARDS.filterNot { it == "followers" })
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var grid: DashboardRecyclerView
            lateinit var frame: FollowerTrendFrame
            lateinit var count: TextView
            var down = 0L
            fun send(action: Int, day: Int, dy: Float = 0f, fraction: Float = day / 6f) {
                val origin = IntArray(2).also(grid::getLocationOnScreen)
                val start = IntArray(2).also(frame::getLocationOnScreen)
                val now = SystemClock.uptimeMillis()
                if (action == MotionEvent.ACTION_DOWN) down = now
                val event = MotionEvent.obtain(down, now, action, start[0] + fraction * frame.width,
                    start[1] + frame.height * .5f + dy, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                event.offsetLocation(-origin[0].toFloat(), -origin[1].toFloat())
                try { grid.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            scenario.onActivity { activity ->
                grid = activity.findViewById(R.id.dashboard_content)
                frame = grid.findViewById(R.id.follower_trend_frame)
                count = frame.findViewById(R.id.followers_value)
                val dates = (7..13).map { LocalDate.of(2026, 12, it) }
                val samples = dates.mapIndexed { i, day ->
                    if (i == 0) null else HistorySample(day.toString(), 100L + i, 0, 0, 0, 0, estimated = i == 1)
                }
                frame.bind(samples, dates, List(7) { null }, List(7) { null },
                    activity.findViewById(R.id.followers_delta), null, "--")
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                send(MotionEvent.ACTION_DOWN, 5, fraction = .87f)
                assertEquals("105", count.text.toString())
                send(MotionEvent.ACTION_MOVE, 4)
                assertEquals("104", count.text.toString())
                send(MotionEvent.ACTION_MOVE, 1, frame.height.toFloat(), fraction = .13f)
                assertEquals("≈101", count.text.toString())
                send(MotionEvent.ACTION_MOVE, 0)
                assertEquals("–", count.text.toString())
                send(MotionEvent.ACTION_MOVE, 3)
                assertEquals("103", count.text.toString())
            }
            SystemClock.sleep(1700)
            scenario.onActivity { activity ->
                assertFalse(activity.editModeController.editMode)
                assertEquals("No timeout under a stationary finger", "103", count.text.toString())
                send(MotionEvent.ACTION_MOVE, 7)
                assertEquals("106", count.text.toString())
                send(MotionEvent.ACTION_UP, 2)
                assertEquals("102", count.text.toString())
            }
            SystemClock.sleep(1700)
            scenario.onActivity {
                assertEquals("106", count.text.toString())
                send(MotionEvent.ACTION_DOWN, 1)
                send(MotionEvent.ACTION_MOVE, 3)
                send(MotionEvent.ACTION_CANCEL, 3)
                assertEquals("106", count.text.toString())
                send(MotionEvent.ACTION_DOWN, 2)
                send(MotionEvent.ACTION_MOVE, 2, -frame.height * .4f)
                assertEquals("Vertical swipe yields to scrolling", androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_DRAGGING, grid.scrollState)
                send(MotionEvent.ACTION_CANCEL, 2)
                assertEquals("106", count.text.toString())
                send(MotionEvent.ACTION_DOWN, 2)
            }
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 200L)
            scenario.onActivity { activity ->
                assertTrue("Stationary hold opens card actions", activity.editModeController.editMode)
                send(MotionEvent.ACTION_UP, 2)
            }
        }
    }

    @Test fun fullWidthTrendFitsPhoneAndFoldableCards() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val base = instrumentation.targetContext
        val week = listOf(8087L, 8093L, 8093L, 8090L, 8088L, 8085L, 8084L).mapIndexed { i, value ->
            HistorySample("Dec ${i + 7}", value, 0, 0, 0, 0)
        }
        instrumentation.runOnMainSync {
            val density = base.resources.displayMetrics.density
            fun px(dp: Int) = (dp * density).roundToInt()
            val sheet = Bitmap.createBitmap(px(524), px(928), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet)
            val selections = Bitmap.createBitmap(px(360), px(160) * 8, Bitmap.Config.ARGB_8888)
            val snapshots = Canvas(selections)
            canvas.drawColor(0xff080808.toInt())
            for ((i, widthDp) in listOf(360, 284, 500, 360, 360).withIndex()) {
                val config = Configuration(base.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (i == 2) Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES
                    fontScale = if (i == 1) 1.3f else 1f
                }
                val context = ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_Twidget)
                val root = LayoutInflater.from(context).inflate(R.layout.metric_card_followers, null, false)
                val chart = root.findViewById<MetricChartView>(R.id.followers_chart)
                val count = root.findViewById<TextView>(R.id.followers_value)
                val title = root.findViewById<TextView>(R.id.metric_label)
                val change = root.findViewById<TextView>(R.id.followers_delta)
                val losses = listOf(6L, 1L, 2L, 3L, null, 0L, 11L)
                TwidgetFonts.dashboardHeading(title)
                TwidgetFonts.setRole(change, TwidgetFonts.Role.CHART_DELTA)
                val dates = (7..13).map { java.time.LocalDate.of(2026, 12, it) }
                if (i == 3) {
                    title.setText(R.string.unfollows)
                    root.findViewById<FollowerTrendFrame>(R.id.follower_trend_frame)
                        .bindLosses(dates, losses, List(7) { if (it == 6) "Dec 12–13" else null }, change)
                    assertTrue(chart.contentDescription.contains("≈11"))
                } else {
                    val samples = when (i) {
                        1 -> week.map { it.copy(followers = it.followers + 12_340_000) }
                        4 -> week.mapIndexed { day, sample -> sample.takeUnless { day < 2 } }
                        else -> week
                    }
                    root.findViewById<FollowerTrendFrame>(R.id.follower_trend_frame)
                        .bind(samples, dates, losses, List(7) { null }, change, -1L, "--")
                }
                TwidgetFonts.applyTo(root)
                val width = px(widthDp)
                val height = px((if (i == 3) DashboardCardType.UNFOLLOWS else DashboardCardType.FOLLOWERS).preferredHeightDp(context))
                DashboardCardDesign.apply(root, height, width)
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, width, height)
                canvas.save()
                canvas.translate((sheet.width - width) / 2f, px(10 + i * 176 + (if (i > 1) 18 else 0)).toFloat())
                root.draw(canvas)
                canvas.restore()
                assertEquals(width - root.paddingStart - root.paddingEnd, chart.width)
                if (i == 3) {
                    val frame = root.findViewById<FollowerTrendFrame>(R.id.follower_trend_frame)
                    assertEquals("≈11", count.text.toString())
                    assertEquals("Dec 12–13", change.text.toString())
                    tap(frame, 5)
                    assertEquals("0", count.text.toString())
                    tap(frame, 3)
                    assertEquals("3", count.text.toString())
                    tap(frame, 4)
                    assertEquals("Missing days return to the latest observation", "≈11", count.text.toString())
                } else {
                    assertTrue(count.left >= 0 && count.right <= chart.width)
                    val original = count.text.toString()
                    val frame = root.findViewById<FollowerTrendFrame>(R.id.follower_trend_frame)
                    if (i == 0) root.draw(snapshots)
                    for (day in (if (i == 4) 2 else 0)..6) {
                        tap(frame, day)
                        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                        root.layout(0, 0, width, height)
                        if (i == 0) {
                            snapshots.translate(0f, height.toFloat())
                            root.draw(snapshots)
                        }
                        val cx = 8f * density + day * (chart.width - 16f * density) / 6
                        assertEquals(cx, chart.trendPointX(day), 1f)
                        assertTrue("Count above day $day", cx >= count.left && cx <= count.right)
                        if (day == 0) assertEquals(0, count.left)
                        if (day == 6) assertEquals(chart.width, count.right)
                        val value = week[day].followers + if (i == 1) 12_340_000L else 0L
                        assertEquals("Tap on day $day", value.toString(), count.text.filter { it.isDigit() }.toString())
                    }
                    if (i == 4) {
                        tap(frame, 2)
                        assertNotEquals(original, count.text.toString())
                        tap(frame, 0)
                    }
                    assertEquals(original, count.text.toString())
                }
                assertTrue("Total fits at $widthDp", count.paint.measureText(count.text.toString()) <= count.width - count.paddingLeft - count.paddingRight + 1)
                assertEquals("Title stays visible at $widthDp", 0, title.layout.getEllipsisCount(0))
                assertTrue(change.layout.getEllipsisCount(change.lineCount - 1) == 0)
            }
            File(base.getExternalFilesDir(null), "follower-trend.png").outputStream().use {
                sheet.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            sheet.recycle()
            File(base.getExternalFilesDir(null), "follower-selections.png").outputStream().use {
                selections.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            selections.recycle()
        }
    }
}
