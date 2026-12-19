package com.tjg.twidget.main

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.GridLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.AppAppearance
import com.tjg.twidget.ui.DashboardCardDesign
import com.tjg.twidget.ui.MetricChartView
import com.tjg.twidget.ui.TwidgetFonts
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class DashboardCardVariantsInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun sideGraphsResizeAndRememberTheChosenSpan() = withDashboardTestLayout { context ->
        val types = listOf(DashboardCardType.FOLLOWING, DashboardCardType.POSTS, DashboardCardType.LIKES)
        TwidgetStore.resetDashboardCards(context)
        TwidgetStore.saveDashboardCards(context, types.map { it.id })
        for (type in types) {
            assertEquals(listOf(1, 2), type.previewSpans)
            assertEquals(2, type.span(context))
            TwidgetStore.setDashboardCardExpanded(context, type.id, false, "other_chart_profile")
            assertEquals(1, type.span(context, "other_chart_profile"))
            assertEquals(2, type.span(context))
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val type = types.first()
            for (span in listOf(1, 2)) {
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    activity.editModeController.setEditMode(true)
                    activity.editModeController.resizeDashboardCard(type)
                    assertEquals(span, type.span(activity))
                }
                instrumentation.waitForIdleSync()
                scenario.recreate()
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val tile = card(activity, type.id)
                    assertEquals(span, tile.getTag(R.id.dashboard_card_span))
                    assertEquals(span == 2, tile.findViewById<View>(R.id.dashboard_stat_context).isShown)
                    assertTrue(tile.findViewById<TextView>(R.id.followers_value).isShown)
                }
            }
        }
    }

    @Test fun sideTrendsKeepTheStatVisibleWhileScrubbing() = withDashboardTestLayout { context ->
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val previous = activity.analytics
                val posts = listOf(450L, 620L, 580L, 1140L, 920L, 780L, 870L).mapIndexed { i, views ->
                    com.tjg.twidget.analytics.PostSummary("https://x.com/test/status/${i + 1}", "Post $i", views,
                        3L, 1L, 1, 0, 2L, System.currentTimeMillis() - (6 - i) * 86400000L,
                        "", "Fixture", activity.selectedAccount, "")
                }
                activity.analytics = com.tjg.twidget.analytics.AnalyticsClient.analyticsFromPosts(
                    activity.selectedAccount, 8000, 7, false, posts, cachedAt = System.currentTimeMillis())
                val accents = linkedMapOf(
                    DashboardCardType.POSTS to R.color.interaction_original_color,
                    DashboardCardType.LIKES to R.color.interaction_likes_color,
                    DashboardCardType.FOLLOWING to R.color.interaction_following_color,
                    DashboardCardType.AVG_VIEWS to R.color.compare_views_color,
                    DashboardCardType.POST_RATE to R.color.interaction_original_color,
                )
                val sheet = Bitmap.createBitmap(activity.dp(360), activity.dp(160) * accents.size * 2, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(sheet)
                try {
                    for ((type, accent) in accents) {
                        val compact = activity.dashboardBinder.createCardPreview(type, 1)
                        val tile = activity.dashboardBinder.createCardPreview(type, 2)
                        fun layout(view: View, widthDp: Int) {
                            val w = activity.dp(widthDp)
                            val h = activity.dp(160)
                            DashboardCardDesign.apply(view, h, w)
                            view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                            view.layout(0, 0, w, h)
                        }
                        layout(compact, 300)
                        assertEquals(View.GONE, compact.findViewById<View>(R.id.dashboard_stat_context).visibility)
                        val stat = tile.findViewById<TextView>(R.id.followers_value)
                        if (type == DashboardCardType.POST_RATE) {
                            val history = listOf(10L, 13L, 14L, 12L, 17L, 17L, 18L, 24L).mapIndexed { i, total ->
                                val date = java.time.LocalDate.now().minusDays(7L - i)
                                com.tjg.twidget.data.HistorySample(date.toString(), 0, 0, total, 0,
                                    date.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                                    postsKnown = i != 5)
                            }
                            stat.text = "2.6"
                            tile.findViewById<TextView>(R.id.stat_detail).text = "+13 · Dec 7–13"
                            DashboardStatContext.bind(activity, type, tile,
                                com.tjg.twidget.data.ProfileStats("Fixture", "test", 0, 0, 24, 0), history, true)
                        }
                        val panel = tile.findViewById<ViewGroup>(R.id.dashboard_stat_context)
                        val chart = descendants(panel).filterIsInstance<MetricChartView>().single()
                        assertEquals("Series colour for $type", activity.getColor(accent), chart.seriesColor)
                        val counts = when (type) {
                            DashboardCardType.POSTS -> listOf(64531L, 64535L, 64551L, 64556L, 64562L, 64592L, 64601L)
                            DashboardCardType.LIKES -> listOf(185586L, 185612L, 185703L, 185729L, 185746L, 185821L, 185856L)
                            DashboardCardType.FOLLOWING -> listOf(1381L, 1385L, 1384L, 1385L, 1388L, 1387L, 1389L)
                            else -> null
                        }
                        if (counts != null) {
                            stat.text = java.text.NumberFormat.getIntegerInstance().format(counts.last())
                            tile.findViewById<TextView>(R.id.stat_detail).apply {
                                text = "+${counts.last() - counts[counts.lastIndex - 1]}"
                                setTextColor(activity.getColor(R.color.dashboard_count_delta))
                            }
                            chart.setOptionalSeries(counts.mapIndexed { i, n -> "Dec ${8 + i}" to n })
                            chart.showSideTrend()
                        }
                        val original = stat.text.toString()
                        val summary = chart.contentDescription.toString()
                        for (width in listOf(284, 500, 360)) {
                            layout(tile, width)
                            assertTrue(stat.width > 0 && stat.right < panel.left)
                            assertTrue(chart.width in 1..(tile.width * 2 / 3))
                        }
                        tile.draw(canvas)
                        canvas.translate(0f, tile.height.toFloat())
                        fun touch(action: Int, fraction: Float) {
                            val event = MotionEvent.obtain(0, 0, action, chart.width * fraction, chart.height * .5f, 0)
                            try { chart.dispatchTouchEvent(event) } finally { event.recycle() }
                        }
                        touch(MotionEvent.ACTION_DOWN, .10f)
                        val first = chart.contentDescription
                        assertNotEquals(summary, first)
                        touch(MotionEvent.ACTION_MOVE, .52f)
                        assertNotEquals(first, chart.contentDescription)
                        assertEquals(original, stat.text.toString())
                        tile.draw(canvas)
                        canvas.translate(0f, tile.height.toFloat())
                        if (type == DashboardCardType.POST_RATE) {
                            touch(MotionEvent.ACTION_MOVE, .36f)
                            assertTrue(chart.contentDescription.endsWith("-2"))
                            touch(MotionEvent.ACTION_MOVE, .70f)
                            assertTrue(chart.contentDescription.endsWith(activity.getString(R.string.milestone_unavailable)))
                        }
                        touch(MotionEvent.ACTION_CANCEL, .52f)
                        assertEquals(summary, chart.contentDescription)
                    }
                    java.io.File(context.getExternalFilesDir(null), "side-trends.png").outputStream().use {
                        sheet.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally {
                    activity.analytics = previous
                    sheet.recycle()
                }
            }
        }
    }

    @Test fun countVariantsResizePersistAndKeepSharedRowHeight() = withDashboardTestLayout { context ->
        TwidgetStore.saveDashboardCards(context, listOf("followers", "follower_count", "follower_ratio", "daily_streak"))
        TwidgetStore.setDashboardCardExpanded(context, "follower_count", false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val graph = card(activity, "followers")
                assertNotNull(graph.findViewById<View>(R.id.followers_chart))
                assertNotNull("The revised graph retains its total", graph.findViewById<View>(R.id.followers_value))
                assertEquals(1, card(activity, "follower_count").getTag(R.id.dashboard_card_span))
                activity.editModeController.setEditMode(true)
                activity.editModeController.resizeDashboardCard(DashboardCardType.FOLLOWER_COUNT)
            }
            SystemClock.sleep(300)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(2, card(activity, "follower_count").getTag(R.id.dashboard_card_span))
                assertTrue(TwidgetStore.isDashboardCardExpanded(activity, "follower_count"))
                val grid = activity.findViewById<com.tjg.twidget.ui.DashboardRecyclerView>(R.id.dashboard_content)
                grid.dashboardCardChildren().groupBy { it.top }.values.forEach { row -> row.forEach { assertEquals(row.first().height, it.height) } }
                val text = card(activity, "follower_count").findViewById<com.tjg.twidget.ui.FollowerCountCardView>(R.id.followers_value)
                val words = requireNotNull(text.fittedLayout()).lines.flatten().map { it.text }
                // The accessibility description adds a spoken explanation of the visible change.
                val spokenChange = activity.getString(R.string.followers_net_today, words.last())
                assertEquals("Written count remains complete", text.contentDescription.toString().removeSuffix(". $spokenChange"),
                    words.joinToString(" "))
            }
            SystemClock.sleep(300)
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals("Size survives recreation", 2, card(activity, "follower_count").getTag(R.id.dashboard_card_span))
                activity.editModeController.setEditMode(true)
                activity.editModeController.resizeDashboardCard(DashboardCardType.FOLLOWER_COUNT)
                assertFalse(TwidgetStore.isDashboardCardExpanded(activity, "follower_count"))
                assertFalse("Charts retain their fixed size", DashboardCardType.FOLLOWERS.supportsSizeVariants)
            }
        }
    }

    @Test fun unfollowsIsOptionalAndBothTrendsUseTheFullWidth() = withDashboardTestLayout { context ->
        TwidgetStore.resetDashboardCards(context)
        assertFalse("unfollows" in TwidgetStore.dashboardCards(context))
        val selected = listOf("followers", "unfollows")
        TwidgetStore.saveDashboardCards(context, selected)
        assertEquals(selected, TwidgetStore.dashboardCards(context))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                for (id in selected) {
                    val tile = card(activity, id)
                    val root = tile.findViewById<View>(R.id.follower_trend_card)
                    val chart = root.findViewById<View>(R.id.followers_chart)
                    assertEquals(root.width - root.paddingStart - root.paddingEnd, chart.width)
                    assertTrue(chart.height > root.height / 2)
                    assertTrue(root.findViewById<TextView>(R.id.metric_label).text.isNotBlank())
                }
            }
        }
    }

    @Test fun tweetPreviewGivesTextPriorityAndRestoresMediaAtWiderWidths() = withDashboardTestLayout { _ ->
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val previous = activity.analytics
                try {
                    val account = activity.selectedAccount
                    val post = com.tjg.twidget.analytics.PostSummary("https://x.com/$account/status/1",
                        "A longer post preview should use the available space for readable text when the card gets narrower.",
                        100, 5, 1, 1, 0, 7, System.currentTimeMillis(), "", "Dashboard fixture", account, "",
                        media = List(2) { com.tjg.twidget.analytics.PostMedia("photo", "", "Fixture media", 128, 100) })
                    activity.analytics = com.tjg.twidget.analytics.AnalyticsClient.analyticsFromPosts(account, 100, 1, false,
                        listOf(post), cachedAt = System.currentTimeMillis()).copy(best = post)
                    val tile = activity.postAnalyticsBinder.createGridCard(DashboardCardType.BEST_POST, account)
                    com.tjg.twidget.ui.TwidgetFonts.applyTo(tile)
                    for (widthDp in listOf(454, 392, 284, 392)) {
                        val width = activity.dp(widthDp)
                        val height = activity.dp(160)
                        repeat(2) {
                            com.tjg.twidget.ui.DashboardCardDesign.apply(tile, height, width)
                            fun forceMeasure(view: View) {
                                view.forceLayout()
                                if (view is ViewGroup) for (i in 0 until view.childCount) forceMeasure(view.getChildAt(i))
                            }
                            forceMeasure(tile)
                            tile.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                            tile.layout(0, 0, width, height)
                        }
                        assertEquals("Media yields to the paragraph and returns on wider cards",
                            if (widthDp < 340) View.GONE else View.VISIBLE, tile.findViewById<View>(R.id.dashboard_post_media).visibility)
                        val report = tile.findViewById<TextView>(R.id.dashboard_view_report)
                        assertTrue("The report action stays available", report.hasOnClickListeners())
                        assertTrue("Report action keeps its full label", report.paint.measureText(report.text.toString()) <=
                            report.width - report.compoundPaddingLeft - report.compoundPaddingRight + 1)
                        fun bounds(view: View) = android.graphics.Rect(0, 0, view.width, view.height).also {
                            (tile as android.view.ViewGroup).offsetDescendantRectToMyCoords(view, it)
                        }
                        val inset = (14f * activity.resources.displayMetrics.density).roundToInt()
                        assertEquals("Heading follows the platform icon and its gutter", inset + activity.dp(26), bounds(tile.findViewById(R.id.dashboard_post_heading)).left)
                        for (id in listOf(R.id.dashboard_post_body, R.id.dashboard_post_divider)) {
                            assertEquals("Tweet content shares one left inset", inset, bounds(tile.findViewById(id)).left)
                        }
                        assertEquals("Report pill shares the right inset", width - inset, bounds(report).right)
                        assertTrue("Heading and report pill share a vertical centre instead of mismatched baselines",
                            kotlin.math.abs(bounds(tile.findViewById(R.id.dashboard_post_heading)).centerY() - bounds(report).centerY()) <= 1)
                        val body = tile.findViewById<TextView>(R.id.dashboard_post_body)
                        assertEquals("The date-only metadata accompanies the paragraph", 2, (body.parent as ViewGroup).childCount)
                        assertEquals("The divider already supplies the section gap", 0, body.paddingTop)
                        assertTrue("The dated paragraph retains at least three complete lines", body.height >= body.lineHeight * 3)
                        assertEquals("Paragraph ends at the bottom inset", height - activity.dp(10), bounds(body).bottom)
                        val media = tile.findViewById<android.view.ViewGroup>(R.id.dashboard_post_media)
                        assertEquals("The two shadowed previews remain stacked without a badge", 2, media.childCount)
                        if (media.visibility == View.VISIBLE) {
                            assertEquals("Preview shares the right inset", width - inset, bounds(media).right)
                            assertEquals("Preview shares the bottom inset", height - inset, bounds(media).bottom)
                            val mediaGap = (16f * activity.resources.displayMetrics.density).roundToInt()
                            assertEquals("Text keeps its clear media gutter through remeasurement", mediaGap, bounds(media).left - bounds(body).right)
                            assertTrue("Thumbnail fits inside the content row", media.getChildAt(0).height <= media.height)
                        }
                        assertTrue("The post itself remains actionable", tile.hasOnClickListeners())
                        assertFalse("Media belongs to the card's single tweet entry point",
                            tile.findViewById<View>(R.id.dashboard_post_media).hasOnClickListeners())
                    }
                    val opened = mutableListOf<android.content.Intent>()
                    val monitor = object : android.app.Instrumentation.ActivityMonitor() {
                        override fun onStartActivity(intent: android.content.Intent): android.app.Instrumentation.ActivityResult? {
                            if (intent.action != android.content.Intent.ACTION_VIEW) return null
                            opened += android.content.Intent(intent)
                            return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null)
                        }
                    }
                    instrumentation.addMonitor(monitor)
                    try {
                        assertTrue(tile.performClick())
                        val intent = opened.single()
                        assertEquals("com.twitter.android", intent.`package`)
                        assertEquals(post.url, intent.dataString)
                        assertTrue("X opens post detail instead of injecting the post into Home",
                            intent.getBooleanExtra("com.x.deeplink.EXTRA_INTERNAL_DEEPLINK", false))
                        assertEquals("Tweet navigation does not detach the caller's task", 0,
                            intent.flags and (android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
                        assertFalse(tile.findViewById<View>(R.id.dashboard_post_media).isClickable)
                        assertEquals(android.net.Uri.parse("android-app://${activity.packageName}"),
                            androidx.core.content.IntentCompat.getParcelableExtra(intent, android.content.Intent.EXTRA_REFERRER, android.net.Uri::class.java))
                    } finally { instrumentation.removeMonitor(monitor) }
                } finally { activity.analytics = previous }
            }
        }
    }

    @Test fun flexPostPreviewLimitsCondensingAndRestoresRegularWidth() = withDashboardTestLayout { context ->
        val originalFont = AppAppearance.font(context)
        try {
            AppAppearance.setFont(context, AppAppearance.Font.ONE_UI_SANS_FLEX)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val previous = activity.analytics
                    try {
                        val account = activity.selectedAccount
                        val post = com.tjg.twidget.analytics.PostSummary("https://x.com/$account/status/1",
                            "This post has a long paragraph next to a thumbnail. ".repeat(6),
                            100, 5, 1, 1, 0, 7, System.currentTimeMillis(), "", "Fixture", account, "",
                            media = listOf(com.tjg.twidget.analytics.PostMedia("photo", "", "Fixture", 128, 100)))
                        activity.analytics = com.tjg.twidget.analytics.AnalyticsClient.analyticsFromPosts(
                            account, 100, 7, false, listOf(post), cachedAt = System.currentTimeMillis())
                            .copy(best = post, postsAnalyzed = 2)
                        val tile = activity.postAnalyticsBinder.createGridCard(DashboardCardType.BEST_POST, account)
                        val body = tile.findViewById<TextView>(R.id.dashboard_post_body)
                        val media = tile.findViewById<ViewGroup>(R.id.dashboard_post_media)
                        val image = (media.getChildAt(0) as ViewGroup).getChildAt(0) as android.widget.ImageView
                        image.visibility = View.VISIBLE
                        image.setImageDrawable(android.graphics.drawable.ColorDrawable(0xff447799.toInt()))
                        val width = activity.dp(454)
                        val height = activity.dp(160)
                        fun layoutCard() {
                            repeat(3) {
                                TwidgetFonts.applyTo(tile)
                                DashboardCardDesign.apply(tile, height, width)
                                tile.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                                tile.layout(0, 0, width, height)
                            }
                        }
                        layoutCard()
                        assertEquals(View.VISIBLE, media.visibility)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        tile.draw(Canvas(bitmap))
                        java.io.File(context.cacheDir, "flex-post-preview.png").outputStream().use {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                        bitmap.recycle()
                        assertTrue(body.layout.getEllipsisCount(body.lineCount - 1) > 0)
                        assertEquals(post.text, body.text.toString())
                        assertSame(TwidgetFonts.FlexStyle.SUPPORTING.face(activity, 90), body.paint.typeface)
                        body.text = "Short post"
                        layoutCard()
                        assertSame(TwidgetFonts.FlexStyle.SUPPORTING.face(activity), body.paint.typeface)
                    } finally {
                        activity.analytics = previous
                    }
                }
            }
        } finally {
            AppAppearance.setFont(context, originalFont)
        }
    }

    @Test fun tweetMediaShadowFadesIntoCardPaddingInBothThemes() = withDashboardTestLayout { context ->
        val originalMode = com.tjg.twidget.ui.AppAppearance.mode(context)
        try {
            for (mode in listOf(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO,
                androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES)) {
                instrumentation.runOnMainSync { com.tjg.twidget.ui.AppAppearance.setMode(context, mode) }
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { activity ->
                        val previous = activity.analytics
                        try {
                            val account = activity.selectedAccount
                            val post = com.tjg.twidget.analytics.PostSummary("https://x.com/$account/status/1",
                                "Exclusive - Here's the Galaxy S27 series' wallpapers! We have rich blues, vibrant pinks, a classy white, and burgundy. Very fruity Download them from @sammygurus below 👇",
                                100, 5, 1, 1, 0, 7, 0, "", "Fixture", account, "",
                                media = listOf(com.tjg.twidget.analytics.PostMedia("photo", "", "Fixture", 128, 100)))
                            activity.analytics = com.tjg.twidget.analytics.AnalyticsClient.analyticsFromPosts(account,
                                100, 1, false, listOf(post), cachedAt = System.currentTimeMillis()).copy(best = post)
                            val tile = activity.postAnalyticsBinder.createGridCard(DashboardCardType.BEST_POST, account) as ViewGroup
                            com.tjg.twidget.ui.TwidgetFonts.applyTo(tile)
                            val width = activity.dp(454)
                            val height = activity.dp(160)
                            repeat(2) {
                                com.tjg.twidget.ui.DashboardCardDesign.apply(tile, height, width)
                                tile.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                                tile.layout(0, 0, width, height)
                            }
                            val media = tile.findViewById<ViewGroup>(R.id.dashboard_post_media)
                            val frame = media.getChildAt(0) as ViewGroup
                            val image = frame.getChildAt(0) as android.widget.ImageView
                            image.visibility = View.VISIBLE
                            image.setImageDrawable(android.graphics.drawable.GradientDrawable().apply {
                                setColor(0xff447799.toInt())
                                cornerRadius = activity.dp(16).toFloat()
                            })
                            tile.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                            tile.layout(0, 0, width, height)
                            fun bounds(view: View) = android.graphics.Rect(0, 0, view.width, view.height).also {
                                tile.offsetDescendantRectToMyCoords(view, it)
                            }
                            val imageBounds = bounds(image)
                            val gap = width - imageBounds.right
                            assertEquals("Thumbnail has equal right and bottom insets", gap, height - imageBounds.bottom)
                            val body = tile.findViewById<TextView>(R.id.dashboard_post_body)
                            val gutter = imageBounds.left - bounds(body).right
                            assertEquals("Single-photo tweet keeps the full text-to-image gutter",
                                (16f * activity.resources.displayMetrics.density).roundToInt(), gutter)
                            val outline = android.graphics.Outline().also { image.outlineProvider.getOutline(image, it) }
                            val outerRadius = com.tjg.twidget.ui.DashboardCardDesign.cornerRadius(tile.background)!!
                            assertEquals("Image corners are concentric with the card", outerRadius - gap, outline.radius, 1f)
                            fun draw() = android.graphics.Bitmap.createBitmap(width, height,
                                android.graphics.Bitmap.Config.ARGB_8888).also { tile.draw(android.graphics.Canvas(it)) }
                            val fixed = draw()
                            val bodyBounds = bounds(body)
                            assertTrue("Text ink stays out of the visible image gutter", (bodyBounds.top until bodyBounds.bottom).all { y ->
                                (bodyBounds.right until imageBounds.left).none { x -> fixed.getPixel(x, y) == body.currentTextColor }
                            })
                            // Reproduce the old parent clipping against the same real card.
                            tile.clipChildren = true
                            tile.clipToPadding = true
                            val clipped = draw()
                            try {
                                // Sample inside the card padding, beyond the thumbnail's own margin.
                                val y = tile.height - tile.paddingBottom + activity.dp(2)
                                val x = bounds(frame).centerX()
                                assertTrue("The soft shadow reaches into the bottom inset in theme $mode",
                                    android.graphics.Color.red(fixed.getPixel(x, y)) < android.graphics.Color.red(clipped.getPixel(x, y)))
                                java.io.File(context.filesDir, "tweet-shadow-$mode.png").outputStream().use {
                                    fixed.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                                }
                            } finally { fixed.recycle(); clipped.recycle() }
                        } finally { activity.analytics = previous }
                    }
                }
            }
        } finally {
            instrumentation.runOnMainSync { com.tjg.twidget.ui.AppAppearance.setMode(context, originalMode) }
        }
    }

    @Test fun catalogueGroupsBothCountSizesAndAddsTheChosenSize() = withDashboardTestLayout { context ->
        TwidgetStore.saveDashboardCards(context, listOf("followers", "daily_streak"))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity -> activity.editModeController.showAddCardDialog() }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                windows().first { it.contentDescription?.startsWith(context.getString(R.string.card_group_metrics) + ", ") == true }.performClick()
            }
            SystemClock.sleep(350)
            InstrumentationRegistry.getArguments().getString("catalogue_visual_pause_ms")?.toLongOrNull()
                ?.coerceIn(0, 30_000)?.takeIf { it > 0 }?.let(SystemClock::sleep)
            instrumentation.runOnMainSync {
                val panel = windows().first { it.transitionName == "catalogue_panel_follower_count" }
                val variants = descendants(panel).filter { it.transitionName?.startsWith("catalogue_variant_follower_count_") == true }
                assertEquals("One panel contains both selectable sizes", 2, variants.size)
                assertTrue(variants.all { it.isShown && it.isClickable })
                variants.first { it.transitionName.endsWith("_2") }.performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(1, TwidgetStore.dashboardCards(activity).count { it == "follower_count" })
                assertTrue(TwidgetStore.isDashboardCardExpanded(activity, "follower_count"))
                assertEquals(2, card(activity, "follower_count").getTag(R.id.dashboard_card_span))
                activity.editModeController.addDashboardCard(DashboardCardType.FOLLOWER_COUNT, 1)
                assertTrue("Duplicate add cannot change the selected size", TwidgetStore.isDashboardCardExpanded(activity, "follower_count"))
            }
        }
    }

    @Test fun profileLayoutsAndSizesStayIndependent() = withDashboardTestLayout { context ->
        val first = listOf("followers", "follower_count", "follower_ratio")
        val second = listOf("daily_streak", "avg_views")
        TwidgetStore.saveDashboardCards(context, first, "layout_profile_a")
        TwidgetStore.saveDashboardCards(context, second, "layout_profile_b")
        TwidgetStore.setDashboardCardExpanded(context, "follower_count", true, "layout_profile_a")
        assertEquals(first, TwidgetStore.dashboardCards(context, "LAYOUT_PROFILE_A"))
        assertEquals(second, TwidgetStore.dashboardCards(context, "layout_profile_b"))
        assertTrue(TwidgetStore.isDashboardCardExpanded(context, "follower_count", "layout_profile_a"))
        TwidgetStore.setDashboardCardExpanded(context, "follower_count", false, "layout_profile_b")
        assertFalse(TwidgetStore.isDashboardCardExpanded(context, "follower_count", "layout_profile_b"))
        assertTrue(TwidgetStore.isDashboardCardExpanded(context, "follower_count", "layout_profile_a"))
        TwidgetStore.resetDashboardCards(context, "layout_profile_b")
        assertEquals(first, TwidgetStore.dashboardCards(context, "layout_profile_a"))
        val accounts = TwidgetStore.accounts(context)
        if (accounts.size >= 2) {
            TwidgetStore.saveDashboardCards(context, first, accounts[0])
            TwidgetStore.saveDashboardCards(context, second, accounts[1])
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.selectedAccount = accounts[0]
                    activity.render(refreshRemote = false)
                    assertEquals(first, cardIds(activity))
                    activity.selectedAccount = accounts[1]
                    activity.render(refreshRemote = false)
                    assertEquals(second, cardIds(activity))
                    activity.selectedAccount = accounts[0]
                    activity.render(refreshRemote = false)
                    assertEquals(first, cardIds(activity))
                }
            }
        }
    }

    @Test fun loadedFollowerAvatarsKeepTheirFullCircularCropAfterRemeasure() = withDashboardTestLayout { context ->
        val account = TwidgetStore.accounts(context).first()
        org.junit.Assume.assumeTrue(com.tjg.twidget.followers.TopFollowersStore.read(context, account).top.isNotEmpty())
        TwidgetStore.saveDashboardCards(context, listOf("followers", "follower_count", "top_followers"), account)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val deadline = SystemClock.uptimeMillis() + 3000
            var loaded = false
            do {
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val avatars = descendants(card(activity, "top_followers")).filterIsInstance<android.widget.ImageView>()
                        .filter { (it.getTag(R.id.profile_image_request) as? String)?.startsWith("profile:") == true }
                    loaded = avatars.isNotEmpty() && avatars.all { it.drawable is android.graphics.drawable.BitmapDrawable }
                    if (loaded) {
                        com.tjg.twidget.ui.DashboardCardDesign.apply(card(activity, "top_followers"), card(activity, "top_followers").height)
                        descendants(card(activity, "top_followers")).filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE }.forEach { text ->
                            assertTrue("Follower heading and row text fit their measured height: ${text.text}",
                                text.layout.height <= text.height - text.compoundPaddingTop - text.compoundPaddingBottom + 1)
                        }
                        avatars.forEach { avatar ->
                            assertEquals("Loaded avatar fills the crop", 0, avatar.paddingLeft + avatar.paddingTop + avatar.paddingRight + avatar.paddingBottom)
                            assertNull("Placeholder surface is removed", avatar.background)
                            assertTrue(avatar.clipToOutline)
                            assertEquals(android.widget.ImageView.ScaleType.CENTER_CROP, avatar.scaleType)
                            val outline = android.graphics.Outline()
                            avatar.outlineProvider.getOutline(avatar, outline)
                            assertTrue("Avatar retains its circular clipping outline", outline.canClip())
                        }
                    }
                }
                if (!loaded) SystemClock.sleep(50)
            } while (!loaded && SystemClock.uptimeMillis() < deadline)
            assertTrue("Cached follower photos finish loading", loaded)
        }
    }

    private fun cardIds(activity: MainActivity): List<String> = activity.dashboardBinder.cardIds()

    private fun card(activity: MainActivity, id: String): ViewGroup =
        activity.findViewById<com.tjg.twidget.ui.DashboardRecyclerView>(R.id.dashboard_content).findViewWithTag(id)

    private fun windows(): List<View> = WindowInspector.getGlobalWindowViews().flatMap(::descendants)
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
}

internal fun withDashboardTestLayout(block: (Context) -> Unit) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val prefs = context.getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE)
    fun layoutKey(key: String) = key.startsWith("dashboard_") || key in setOf("refresh_on_launch", "username", "onboarded")
    val saved = prefs.all.filterKeys(::layoutKey)
    try {
        prefs.edit().putBoolean("refresh_on_launch", false).putBoolean("onboarded", true).apply {
            if (TwidgetStore.accounts(context).isEmpty()) putString("username", "dashboard_fixture")
        }.commit()
        TwidgetStore.dashboardCards(context)
        block(context)
    } finally {
        prefs.edit().apply {
            prefs.all.keys.filter(::layoutKey).forEach(::remove)
            saved.forEach { (key, value) -> when (value) {
                is String -> putString(key, value)
                is Boolean -> putBoolean(key, value)
                is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
            } }
        }.commit()
    }
}
