package com.tjg.twidget.ui

import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import com.tjg.twidget.R
import kotlin.math.roundToInt

/** Content priorities depend on each card's real width, including live resize frames. */
internal object DashboardCardDensity {
    fun apply(root: View, widthPx: Int) {
        if (widthPx <= 0) return
        val density = root.resources.displayMetrics.density
        val widthDp = widthPx / density
        fun dp(value: Float) = (value * density).roundToInt()

        root.findViewById<View>(R.id.dashboard_stat_header)?.let { header ->
            val panel = root.findViewById<ViewGroup>(R.id.dashboard_stat_context)
            val graph = panel != null && (0 until panel.childCount).any { panel.getChildAt(it) is MetricChartView }
            val inset = dp(if (graph) 10f else 14f)
            root.setPadding(inset, dp(10f), inset, dp(10f))
            header.minimumHeight = dp(24f)
            val label = root.findViewById<TextView>(R.id.metric_label)
            TextViewCompat.setAutoSizeTextTypeWithDefaults(label, TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE)
            label.maxLines = if (root.resources.configuration.fontScale > 1.3f) 2 else 1
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            TwidgetFonts.dashboardHeading(label)
            val streak = root.getTag(R.id.dashboard_stat_streak) == true
            root.findViewById<ImageView>(R.id.metric_platform_icon).apply {
                visibility = if (streak && widthDp >= 170f) View.VISIBLE else View.GONE
                layoutParams.width = dp(16f)
                layoutParams.height = dp(16f)
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8f)
            }
            val value = root.findViewById<CardValueTextView>(R.id.followers_value)
            value.applyDesignScale(1f)
            value.configure(if (streak) 64f else 56f, 100, minimumWidth = 85)
            root.findViewById<TextView>(R.id.stat_detail).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                layoutParams.height = maxOf(dp(20f), paint.fontMetricsInt.bottom - paint.fontMetricsInt.top)
                visibility = if (text.isNotBlank()) View.VISIBLE else View.GONE
            }
        }

        root.findViewById<View>(R.id.dashboard_post_heading)?.let { label ->
            val inset = dp(14f)
            root.setPadding(inset, dp(10f), inset, dp(10f))
            (label.parent as View).minimumHeight = dp(24f)
            (label.layoutParams as ViewGroup.MarginLayoutParams).apply {
                marginStart = 0
                marginEnd = if (root.findViewById<View>(R.id.dashboard_view_report) != null) dp(8f) else 0
            }
            root.findViewById<View>(R.id.dashboard_post_divider)?.let { divider ->
                (divider.layoutParams as ViewGroup.MarginLayoutParams).apply {
                    height = dp(1f)
                    topMargin = dp(8f)
                    bottomMargin = dp(8f)
                }
            }
            root.findViewById<View>(R.id.dashboard_view_report)?.setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            root.findViewById<View>(R.id.dashboard_post_body)?.setPadding(0, 0, 0, 0)
            root.findViewById<DashboardPostMediaLayout>(R.id.dashboard_post_media)?.let { media ->
                val gap = dp(16f)
                (media.layoutParams as ViewGroup.MarginLayoutParams).apply {
                    width = media.preferredWidth
                    marginStart = gap
                    // Match the card's end inset without reducing the post's text area.
                    bottomMargin = root.paddingEnd - root.paddingBottom
                    // Card design reapplies margins during measurement. Resolve
                    // the relative gutter before LinearLayout measures the text.
                    resolveLayoutDirection(root.layoutDirection)
                }
                val copyWidth = widthPx - inset * 2 - media.preferredWidth - gap
                media.visibility = if (copyWidth >= dp(208f)) View.VISIBLE else View.GONE
            }
        }
    }
}
