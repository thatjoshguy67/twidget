package com.tjg.twidget.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import android.widget.TextView
import com.tjg.twidget.R
import com.tjg.twidget.core.AppLocales
import com.tjg.twidget.data.HistorySample
import com.tjg.twidget.data.TwidgetStore
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** Keep the count as native text. The chart and the callout share the same day slots. */
class FollowerTrendFrame(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private val count by lazy { findViewById<TextView>(R.id.followers_value) }
    private val chart by lazy { findViewById<MetricChartView>(R.id.followers_chart) }
    private var selectedIndex = -1

    internal fun bind(
        samples: List<HistorySample?>, dates: List<LocalDate>, losses: List<Long?>, ranges: List<String?>,
        detail: TextView, delta: Long?, fallback: String,
    ) {
        val format = NumberFormat.getIntegerInstance(AppLocales.applicationLocale())
        val captions = dates.mapIndexed { i, date ->
            val loss = losses[i]?.let { value ->
                ranges[i]?.let { context.getString(R.string.followers_observed_losses, "≈${format.format(value)}", it) }
                    ?: context.getString(R.string.chart_unfollows, format.format(value))
            }
            if (ranges[i] != null && loss != null) loss else dateLabel(date) + loss?.let { " · $it" }.orEmpty()
        }
        val change = delta?.takeUnless { it == 0L }
        showWeek(dates, samples.map { sample -> sample?.takeIf { it.followersKnown }?.followers },
            samples.map { it?.estimated == true }, captions, detail, fallback, lossesOnly = false,
            summary = change?.let { context.getString(R.string.followers_net_today, TwidgetStore.signedNumber(it)) }.orEmpty(),
            summaryColor = if ((change ?: 0) < 0) R.color.metric_red else R.color.dashboard_count_delta)
    }

    /** A cached week without imported estimates or loss annotations. */
    internal fun bindObservations(week: List<Pair<LocalDate, Long?>>, detail: TextView, delta: Long?) {
        val (dates, counts) = week.unzip()
        showWeek(dates, counts, List(dates.size) { false }, dates.map(::dateLabel), detail, "", lossesOnly = false,
            summary = delta?.let { context.getString(R.string.followers_net_today, TwidgetStore.signedNumber(it)) }.orEmpty(),
            summaryColor = if ((delta ?: 0) < 0) R.color.metric_red else R.color.dashboard_count_delta)
    }

    internal fun bindLosses(
        dates: List<LocalDate>, losses: List<Long?>, ranges: List<String?>, detail: TextView,
        fallback: String = "", interval: String = "",
    ) {
        showWeek(dates, losses, ranges.map { it != null }, dates.mapIndexed { i, day -> ranges[i] ?: dateLabel(day) },
            detail, fallback, lossesOnly = true, summary = interval)
    }

    private fun dateLabel(date: LocalDate) =
        AppLocales.formatDate(date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())

    private fun showWeek(
        dates: List<LocalDate>, values: List<Long?>, estimated: List<Boolean>, captions: List<String>,
        detail: TextView, fallback: String, lossesOnly: Boolean, summary: String,
        summaryColor: Int = R.color.oneui_text_secondary,
    ) {
        count.background = if (lossesOnly) {
            context.trendCallout(context.getColor(R.color.metric_red), context.getColor(R.color.chart_loss_start))
        } else context.trendCallout(context.getColor(R.color.twidget_blue))
        count.setTextColor(android.graphics.Color.BLACK)
        TwidgetFonts.setRole(count, TwidgetFonts.Role.CHART_VALUE)
        val format = NumberFormat.getIntegerInstance(AppLocales.applicationLocale())
        val totals = values.mapIndexed { i, value ->
            value?.let { (if (estimated[i]) "≈" else "") + format.format(it) } ?: "—"
        }
        val days = dates.mapIndexed { i, date ->
            val label = when {
                i == dates.lastIndex -> context.getString(R.string.dashboard_today)
                i == 0 || dates[i - 1].month != date.month -> dateLabel(date)
                else -> format.format(date.dayOfMonth)
            }
            FollowerTrendPlot.Day(label, values[i], estimated[i], "${captions[i]}  ${if (values[i] == null) context.getString(R.string.milestone_unavailable) else totals[i]}")
        }
        val latest = values.indexOfLast { it != null }
        chart.setTrend(days, lossesOnly)
        val description = chart.contentDescription
        fun select(active: Int) {
            val index = if (active >= 0) active else latest
            selectedIndex = index
            count.text = if (index < 0) fallback else totals[index]
            count.contentDescription = if (count.text == "—") context.getString(R.string.milestone_unavailable) else null
            count.visibility = if (count.text.isEmpty()) GONE else VISIBLE
            val showDate = index >= 0 && (lossesOnly || active >= 0 || index != dates.lastIndex)
            detail.text = if (showDate) captions[index] else summary
            detail.setTextColor(context.getColor(if (showDate) R.color.oneui_text_secondary else summaryColor))
            chart.contentDescription = if (active >= 0) days[active].tooltip else description
            requestLayout()
        }
        chart.onDaySelected = ::select
        select(-1)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        chart.calloutHeight = count.height
        val center = chart.left + chart.trendPointX(selectedIndex)
        val start = (center - count.width / 2f).roundToInt().coerceIn(0, (width - count.width).coerceAtLeast(0))
        count.offsetLeftAndRight(start - count.left)
    }
}
