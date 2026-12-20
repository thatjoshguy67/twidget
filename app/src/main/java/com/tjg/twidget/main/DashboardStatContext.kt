package com.tjg.twidget.main

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.tjg.twidget.R
import com.tjg.twidget.settings.ReportSite
import com.tjg.twidget.analytics.ActivityClient
import com.tjg.twidget.core.AppLocales
import com.tjg.twidget.data.DailyStreakStore
import com.tjg.twidget.data.HistorySample
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.TwidgetFonts
import com.tjg.twidget.ui.seriesGradientEnd
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal object DashboardPeriods {
    fun label(history: List<HistorySample>): String {
        val known = history.filterNot { it.estimated }.sortedBy { it.timestamp }
        if (known.isEmpty()) return ""
        val first = AppLocales.formatDate(known.first().timestamp, "MMMd")
        val last = AppLocales.formatDate(known.last().timestamp, "MMMd")
        return if (first == last) first else "$first–$last"
    }
}

/** Extra space carries evidence, with explicit sample/period labels. */
internal object DashboardStatContext {
    fun bind(activity: MainActivity, card: DashboardCardType, root: View, stats: ProfileStats,
        history: List<HistorySample>, expanded: Boolean, fullHistory: List<HistorySample> = history) {
        root.setTag(R.id.dashboard_stat_expanded, expanded)
        val panel = root.findViewById<LinearLayout>(R.id.dashboard_stat_context) ?: return
        panel.removeAllViews()
        panel.gravity = Gravity.TOP
        val compactDetail = root.findViewById<TextView>(R.id.stat_detail)?.text ?: ""
        root.setTag(R.id.dashboard_stat_detail_compact, compactDetail)
        root.setTag(R.id.dashboard_stat_detail_expanded, compactDetail)
        fun footerContext(value: String) {
            root.setTag(R.id.dashboard_stat_detail_expanded, listOf(compactDetail, value).filter { it.isNotBlank() }.joinToString("\n"))
        }
        val descriptions = mutableListOf<String>()
        fun dp(n: Int) = (n * activity.resources.displayMetrics.density).roundToInt()
        fun text(value: String, size: Float = 12f, strong: Boolean = false) = TextView(activity).apply {
            text = value; textSize = size; includeFontPadding = false
            typeface = TwidgetFonts.forApp(activity, if (strong) 700 else 400)
            setTextColor(activity.getColor(if (strong) R.color.oneui_text_primary else R.color.oneui_text_secondary))
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        fun caption(value: String) {
            if (value.isBlank()) return
            descriptions += value
            panel.addView(text(value), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        var rowCount = 0
        val rowLimit = if (activity.resources.configuration.fontScale >= 1.6f) 1 else if (activity.resources.configuration.fontScale >= 1.3f) 2 else 3
        fun row(label: String, value: String) {
            if (rowCount++ >= rowLimit) return
            descriptions += "$label: $value"
            panel.addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = true
                addView(text(label), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
                addView(text(value, 14f, true), LinearLayout.LayoutParams(-2, -2))
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        fun string(id: Int) = activity.getString(id)
        fun count(n: Long) = TwidgetStore.compactNumber(n)
        fun trend(values: List<Long?>, labels: List<String>): Boolean {
            if (values.isEmpty() || values.all { it == null }) return false
            panel.addView(com.tjg.twidget.ui.MetricChartView(activity).apply {
                compactCardInsets = true
                zeroBasedScale = true
                seriesColor = activity.getColor(card.trendColor)
                setOptionalSeries(labels.zip(values))
                showSideTrend()
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            return true
        }
        val data by lazy { activity.dashboardAnalytics }
        val real = history.filterNot { it.estimated }.sortedBy { it.timestamp }
        val period = DashboardPeriods.label(real)
        when (card) {
            DashboardCardType.FOLLOWER_RATIO, DashboardCardType.AUDIENCE_BALANCE -> {
                val maximum = maxOf(stats.followersCount, stats.followingsCount, 1L)
                fun comparison(label: String, known: Boolean, amount: Long, color: Int) {
                    descriptions += "$label: ${if (known) amount else "—"}"
                    val group = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    group.addView(LinearLayout(activity).apply {
                        gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = true
                        addView(text(label, 14f), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                        addView(text(if (known) count(amount) else "—", 16f, true), LinearLayout.LayoutParams(-2, -2))
                    })
                    if (known && activity.resources.configuration.fontScale < 1.6f) {
                        group.addView(ComparisonBar(activity, amount.toFloat() / maximum,
                            activity.getColor(color)).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
                            LinearLayout.LayoutParams(-1, dp(10)).apply { topMargin = dp(6) })
                    }
                    panel.addView(group, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
                }
                comparison(string(R.string.followers), stats.followersKnown, stats.followersCount, R.color.twidget_blue)
                comparison(string(R.string.following), stats.followingKnown, stats.followingsCount, R.color.interaction_following_color)
            }
            DashboardCardType.DAILY_STREAK -> {
                val snapshot = ActivityClient.snapshot(activity, stats.userName)
                val days = DailyStreakStore.activeDays(activity, stats.userName)
                val week = (6L downTo 0L).map { LocalDate.now().minusDays(it) }
                descriptions += string(R.string.dashboard_activity_week)
                panel.gravity = Gravity.CENTER_VERTICAL
                panel.addView(LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    week.forEach { day ->
                        val active = day.toString() in days
                        val known = active || StreakCardPolicy.covers(snapshot, day)
                        addView(LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            addView(View(activity).apply {
                                background = android.graphics.drawable.GradientDrawable().apply {
                                    shape = android.graphics.drawable.GradientDrawable.OVAL
                                    val muted = activity.getColor(R.color.oneui_text_secondary)
                                    setColor(if (active) activity.getColor(R.color.metric_green) else if (known) (muted and 0x00ffffff) or 0x33000000 else android.graphics.Color.TRANSPARENT)
                                    if (!known) setStroke(dp(1), (muted and 0x00ffffff) or 0x66000000)
                                }
                                contentDescription = day.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL).withLocale(AppLocales.applicationLocale())) + ": " +
                                    activity.getString(if (active) R.string.streak_day_active else if (known) R.string.streak_day_inactive else R.string.streak_day_unknown)
                            }, LinearLayout.LayoutParams(dp(18), dp(18)))
                            addView(text(day.format(java.time.format.DateTimeFormatter.ofPattern("EEEEE", AppLocales.applicationLocale())), 11f).apply {
                                gravity = Gravity.CENTER
                            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                    }
                }, LinearLayout.LayoutParams(-1, -2))
                val best = if (snapshot.longestStreak == 0 && StreakCardPolicy.state(snapshot) == StreakCardState.UNKNOWN)
                    string(R.string.streak_day_unknown) else "${string(R.string.dashboard_best_streak)} ${snapshot.longestStreak}"
                descriptions += best
                root.setTag(R.id.dashboard_stat_detail_expanded, best)
            }
            DashboardCardType.POST_RATE -> {
                val points = DashboardDailyPosts.points(fullHistory, stats)
                val dates = points.map { AppLocales.formatDate(it.timestamp, "MMMd") }
                val range = "${dates.first()}–${dates.last()}"
                descriptions += range
                val hasPlot = trend(points.map { it.net }, dates)
                val observed = points.mapNotNull { it.net }
                val net = if (observed.isNotEmpty()) TwidgetStore.signedNumber(observed.sum()) else "—"
                descriptions += "${string(R.string.dashboard_net_posts)}: $net"
                if (!hasPlot) { caption(range); row(string(R.string.dashboard_net_posts), net) }
            }
            DashboardCardType.ENGAGEMENT_RATE, DashboardCardType.AVG_ENGAGEMENTS, DashboardCardType.MEDIAN_ENGAGEMENTS -> {
                val sample = if (card == DashboardCardType.ENGAGEMENT_RATE) data.rate else data.engagements
                val posts = sample.posts
                if (card != DashboardCardType.MEDIAN_ENGAGEMENTS && sample.csv.isNotEmpty()) {
                    caption(string(R.string.dashboard_imported))
                    row(string(R.string.x_engagements), count(sample.csv.sumOf { requireNotNull(it.engagements) }))
                    if (card == DashboardCardType.ENGAGEMENT_RATE)
                        row(string(R.string.x_impressions), count(sample.csv.sumOf { requireNotNull(it.impressions) }))
                    else row(string(R.string.posts), count(sample.csv.sumOf { requireNotNull(it.postsCreated) }))
                } else if (posts.isNotEmpty()) {
                    row(string(R.string.dashboard_likes), count(posts.sumOf { it.likes }))
                    row(string(R.string.dashboard_replies), count(posts.sumOf { it.replies }))
                    row(string(R.string.dashboard_reposts), count(posts.sumOf { it.reposts + it.quotes }))
                } else caption(compactDetail.toString())
            }
            DashboardCardType.AVG_VIEWS -> {
                val recent = data.views.posts.takeLast(14)
                if (recent.isNotEmpty()) {
                    val plotted = recent.map { it.views }
                    val sorted = plotted.sorted()
                    val middle = sorted.size / 2
                    val median = (sorted[middle].toDouble() + sorted[(sorted.size - 1) / 2]) / 2
                    val scope = activity.getString(R.string.plot_coverage, plotted.size)
                    val detail = "${string(R.string.dashboard_median)} ${count(median.roundToLong())} · $scope"
                    descriptions += detail
                    footerContext(detail)
                    trend(plotted, recent.map { AppLocales.formatDate(it.timestamp, "MMMd") })
                } else if (data.views.csv.isNotEmpty()) {
                    row(string(R.string.x_impressions), count(data.views.csv.sumOf { requireNotNull(it.impressions) }))
                    row(string(R.string.posts), count(data.views.csv.sumOf { requireNotNull(it.postsCreated) }))
                } else caption(compactDetail.toString())
            }
            DashboardCardType.TOTAL_VIEWS -> {
                val top = data.views.posts.sortedByDescending { it.views }.take(3)
                if (top.isEmpty()) caption(compactDetail.toString())
                top.forEachIndexed { i, post -> row(post.timestamp.takeIf { it > 0 }?.let { AppLocales.formatDate(it, "MMMd") } ?: activity.getString(R.string.dashboard_post_rank, i + 1), count(post.views)) }
            }
            DashboardCardType.LIKES_PER_POST -> {
                val sample = data.posts.filter { it.likesKnown }
                if (sample.isEmpty()) {
                    caption(activity.syncController.postStatus())
                    if (activity.syncController.postsFailed) {
                        panel.addView(ReportSite.DASHBOARD.button(activity, R.string.stats_failed))
                    }
                } else {
                    row(string(R.string.x_likes_received), count(sample.sumOf { it.likes }))
                    row(string(R.string.posts), count(sample.size.toLong()))
                }
            }
            DashboardCardType.X_IMPRESSIONS, DashboardCardType.X_ENGAGEMENTS,
            DashboardCardType.X_PROFILE_VISITS, DashboardCardType.X_LIKES_RECEIVED -> {
                val imports = activity.importedAnalytics.filter { card.importedValue(it) != null }.sortedBy { it.date }
                caption(string(R.string.dashboard_imported))
                row(string(R.string.dashboard_days), imports.size.toString())
                imports.lastOrNull()?.let { caption(AppLocales.date(it.date)) }
            }
            else -> {
                val known = real.filter { it.followersKnown }
                descriptions += period.ifBlank { string(R.string.dashboard_coverage) }
                if (known.size >= 2) {
                    trend(known.zipWithNext().map { (a,b) -> b.followers - a.followers }, known.drop(1).map { it.dayLabel })
                    val net = TwidgetStore.signedNumber(known.last().followers - known.first().followers)
                    descriptions += "${string(R.string.dashboard_net_growth)}: $net"
                    footerContext(activity.getString(R.string.dashboard_period_net, net, period))
                } else caption(string(R.string.dashboard_no_comparison))
            }
        }
        // The last evidence row shares the card's bottom inset. Weighted plots
        // consume the remaining height rather than leaving a fixed-height gap.
        (panel.getChildAt(panel.childCount - 1)?.layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = 0
        root.contentDescription = listOfNotNull(root.contentDescription?.toString(), descriptions.joinToString(". ")).joinToString(". ")
    }

    /** Both counts use the same scale, so a 5.8× ratio reads visually too. */
    private class ComparisonBar(context: Context, private val fraction: Float, private val accent: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var fill: android.graphics.Shader? = null
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
            fill = android.graphics.LinearGradient(if (rtl) w.toFloat() else 0f, 0f,
                if (rtl) 0f else w.toFloat(), 0f, accent, context.seriesGradientEnd(accent), android.graphics.Shader.TileMode.CLAMP)
        }
        override fun onDraw(canvas: Canvas) {
            val radius = height / 2f
            paint.color = context.getColor(R.color.oneui_text_secondary); paint.alpha = 35
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
            paint.color = accent; paint.alpha = 255; paint.shader = fill
            val length = maxOf(height.toFloat(), width * fraction.coerceIn(0f, 1f)).coerceAtMost(width.toFloat())
            if (fraction > 0) {
                val left = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) width - length else 0f
                canvas.drawRoundRect(left, 0f, left + length, height.toFloat(), radius, radius, paint)
            }
            paint.shader = null
        }
    }

}
